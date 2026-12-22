package com.superagent.worker.hub;

import com.superagent.core.process.LaunchSpec;
import com.superagent.core.process.LaunchedProcess;
import com.superagent.core.process.ProcessLauncher;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.workspace.WorkspaceFiles;
import com.superagent.core.workspace.WorkspaceRef;
import com.superagent.runtime.process.Processes;
import com.superagent.runtime.workspace.Workspaces;
import com.superagent.worker.remote.RemoteProcessLauncher;
import com.superagent.worker.remote.RemoteWorkspaceFiles;
import com.superagent.worker.remote.WorkerLink;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

/**
 * Sends each run and each workspace call to the Worker it belongs to, over its connection; one on this machine
 * ({@code local}) is refused. A Worker is the current company's; one that isn't connected now fails the call (an
 * IOException: not run, not done) rather than anything running elsewhere.
 */
@Component
public class Routing {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Routing.class);
    /** The company's address as people (and Workers) reach it: Settings → Basic. */
    static final String PUBLIC_URL = "app.public-url";

    private final WorkerRegistry registry;
    private final com.superagent.worker.remote.Transfers transfers;
    private final com.superagent.core.settings.SystemSettingStore settings;
    private volatile int port;
    private final java.util.Set<String> warned = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @org.springframework.beans.factory.annotation.Autowired
    public Routing(WorkerRegistry registry, HttpTransfers transfers, com.superagent.core.settings.SystemSettingStore settings,
                   @org.springframework.beans.factory.annotation.Value("${server.port:18080}") int port) {
        this.registry = registry;
        this.transfers = transfers;
        this.settings = settings;
        this.port = port;
    }

    public Routing(WorkerRegistry registry, HttpTransfers transfers) {
        this(registry, transfers, null, 0);
    }

    private WorkerRoom room; // null in tests: no waiting for room
    private com.superagent.core.worker.WorkerStore workers; // null in tests: no personal Workers known
    private IsolationSettings isolation; // null in tests: no expected isolation level
    private SandboxService sandboxes; // null in tests: no persistent sandboxes

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSandboxes(SandboxService sandboxes) {
        this.sandboxes = sandboxes;
    }
    private com.superagent.core.audit.AuditRecorder audit; // null in tests: nothing recorded

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWorkers(com.superagent.core.worker.WorkerStore workers) {
        this.workers = workers;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setIsolation(IsolationSettings isolation) {
        this.isolation = isolation;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(com.superagent.core.audit.AuditRecorder audit) {
        this.audit = audit;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRoom(WorkerRoom room) {
        this.room = room;
    }

    // null in tests: run tokens aren't bound. Looked up per run, not at start (the gateway's keys depend back on this).
    private org.springframework.beans.factory.ObjectProvider<com.superagent.core.gateway.WorkerGateway> gateway;

    @org.springframework.beans.factory.annotation.Autowired
    void setGateway(org.springframework.beans.factory.ObjectProvider<com.superagent.core.gateway.WorkerGateway> gateway) {
        this.gateway = gateway;
    }

    /**
     * This router's own address in a cluster (superagent.node.advertise-url): a run's MCP grant and file transfers live
     * in this router's memory, so a Worker must call back here, not whichever router the company's public address
     * lands on. Blank on a single node: the company's public address as before.
     */
    private volatile String advertise = "";

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAdvertise(@org.springframework.beans.factory.annotation.Value("${superagent.node.advertise-url:}") String url) {
        this.advertise = url == null ? "" : url.strip().replaceAll("/+$", "");
    }

    /** Tests: large files go in their messages too. */
    Routing(WorkerRegistry registry) {
        this(registry, null, null, 0);
    }

    /** The port this server really listens on (0 in the config means one picked at start). */
    @org.springframework.context.event.EventListener
    void started(org.springframework.boot.web.context.WebServerInitializedEvent event) {
        port = event.getWebServer().getPort();
    }

    /**
     * A run leaving for a Worker: this server's loopback address in it (its MCP tools) becomes the company's
     * public address. Without one it's left as is (right only for a Worker on this machine), with a warning. The
     * embedded Worker is on this machine: loopback is the way here for it.
     */
    LaunchSpec outbound(LaunchSpec spec) throws IOException {
        com.superagent.core.gateway.WorkerGateway g = gateway == null ? null : gateway.getIfAvailable();
        if (g != null) {
            g.sentTo(spec.worker(), spec); // its run token, if any, is good on that Worker alone
        }
        LaunchSpec out = withIsolation(spec);
        if (settings == null || port <= 0 || WorkerService.embeddedId().equals(spec.worker())) {
            return out;
        }
        String company = TenantContext.current().orElse("");
        String base = !advertise.isEmpty() ? advertise
                : settings.all().getOrDefault(PUBLIC_URL, "").strip().replaceAll("/+$", "");
        if (base.isEmpty()) {
            if (warned.add(company)) {
                log.warn("company {} has no public address (Settings → Basic): a Worker on another machine can't reach "
                        + "this server's MCP tools", company);
            }
            return out;
        }
        return PublicAddress.forWorker(out, port, base);
    }

    /**
     * The spec with the isolation level its Worker is expected to run at: the Worker's own desired level, else the
     * platform default. A Worker that can't run that level is refused here too (never run it at a weaker one); an
     * expectation of none leaves the spec as it is (the Worker's own default level).
     */
    private LaunchSpec withIsolation(LaunchSpec spec) throws IOException {
        if (isolation == null || workers == null || spec.local()) {
            return spec;
        }
        com.superagent.core.worker.Worker w = workers.find(spec.worker()).orElse(null);
        if (w == null) {
            return spec;
        }
        String expected = isolation.expected(w.desiredIsolation());
        if (expected == null) {
            return spec;
        }
        java.util.List<String> supported = IsolationSettings.supported(w);
        if (!supported.contains(expected)) {
            String why = "没有满足隔离期望级别（" + expected + "）的执行机器：Worker「" + w.name() + "」只能运行 "
                    + (supported.isEmpty() ? "无" : String.join(" / ", supported))
                    + "。不会降级运行；调整「执行机器」页的期望级别，或接入支持该级别的机器后继续";
            log.warn("Worker {} refused a run: it can't run isolation {} (it can: {})", w.id(), expected, supported);
            if (audit != null) {
                audit.record(com.superagent.core.audit.AuditRecorder.SYSTEM, "isolation.refuse", "worker", w.id(),
                        w.name(), "expected " + expected + "; can run " + supported);
            }
            throw new IOException(why);
        }
        LaunchSpec out = spec.isolation(expected);
        SandboxService sb = sandboxes;
        if (sb != null && com.superagent.core.worker.IsolationLevel.rank(expected)
                >= com.superagent.core.worker.IsolationLevel.rank(com.superagent.core.worker.IsolationLevel.DOCKER)) {
            com.superagent.core.sandbox.Sandbox box = sb.forWorkspace(w.id(), spec.workdir()).orElse(null);
            if (box != null) {
                com.superagent.core.sandbox.Sandbox running = com.superagent.core.sandbox.Sandbox.STATUS_RUNNING
                        .equals(box.status()) && box.containerRef() != null ? box : sb.acquireById(box.id());
                if (running.containerRef() != null) {
                    out = out.sandbox(running.containerRef()).sandboxHome(sb.homeOf(running))
                            .sandboxMaxRuns(sb.maxRuns());
                    sb.touch(running.id());
                }
            }
        }
        return out;
    }

    /** In front of the static holders every caller goes through. */
    @PostConstruct
    void install() {
        Processes.use(launcher());
        Workspaces.use(files());
    }

    /** Runs to their Worker. */
    public ProcessLauncher launcher() {
        return new Launcher();
    }

    /** Workspace calls to their Worker. */
    public WorkspaceFiles files() {
        return new Files();
    }

    /**
     * Nothing is done on this machine (v0.4 §2: the control plane runs nothing, and reads or writes no workspace),
     * the platform's own work included: refused, never fallen back to.
     */
    static IOException notHere(String what) {
        return new IOException("控制面不在本机" + what + "：运行和工作区都在执行机器上");
    }

    private static String program(LaunchSpec spec) {
        String first = spec.argv().isEmpty() ? "?" : spec.argv().get(0);
        return java.nio.file.Path.of(first).getFileName().toString();
    }

    WorkerLink link(String worker) throws IOException {
        // A run is always some company's; the Worker is the platform's, and keeps each company in its own directories.
        String company = TenantContext.current().orElseThrow(() -> new IOException("Worker " + worker + " outside a company: refused"));
        // An employee's own computer works for their company only, whatever asked (v0.4 §7).
        if (workers != null && workers.find(worker).filter(com.superagent.core.worker.Worker::personal)
                .filter(w -> !company.equals(w.companyId())).isPresent()) {
            throw new IOException("Worker " + worker + " is an employee's own computer in another company: refused");
        }
        return registry.link(worker)
                .orElseThrow(() -> new IOException("Worker " + worker + " isn't connected now"));
    }

    final class Launcher implements ProcessLauncher {
        @Override
        public LaunchedProcess launch(LaunchSpec spec) throws IOException {
            if (!spec.local()) {
                // The last point before it leaves: whatever path built it, a company Key never goes to an employee's
                // own computer (v0.4 §7); runs there use the account its CLI is signed in to.
                if (spec.companyKey() && workers != null
                        && workers.find(spec.worker()).filter(com.superagent.core.worker.Worker::personal).isPresent()) {
                    throw new IOException("这一轮带着公司的模型凭证，不能发到员工自己的电脑上：员工电脑上只用本机 CLI 登录的账号");
                }
                WorkerLink link = link(spec.worker());
                if (spec.key() != null && link.holds(spec.key())) {
                    return new RemoteProcessLauncher(link).launch(spec); // taken back: it already runs there
                }
                WorkerRoom r = room;
                if (r == null) {
                    return new RemoteProcessLauncher(link).launch(outbound(spec));
                }
                String company = spec.company() != null ? spec.company() : TenantContext.require();
                r.take(link, company);
                long sent = System.nanoTime();
                try {
                    LaunchedProcess started = new RemoteProcessLauncher(link).launch(outbound(spec)); // counted among its runs from here
                    long ms = (System.nanoTime() - sent) / 1_000_000;
                    com.superagent.core.timing.Dispatch.took(ms);
                    if (ms >= 1000) {
                        // The Worker logs its own part of a slow start: the rest is the way there and back.
                        log.info("starting {} on Worker {} took {} ms", program(spec), link.worker(), ms);
                    }
                    return started;
                } finally {
                    r.taken(link.worker(), company);
                }
            }
            throw notHere("执行 " + program(spec));
        }

        @Override
        public void discard(String worker, String key) {
            if (worker == null || com.superagent.core.workspace.WorkspaceRef.LOCAL.equals(worker)) {
                return;
            }
            try {
                link(worker).discard(key);
            } catch (IOException e) {
                // not connected: nothing is held there (the Worker ends it with the grace)
            }
        }

        @Override
        public boolean holds(String worker, String key) {
            if (worker == null || com.superagent.core.workspace.WorkspaceRef.LOCAL.equals(worker)) {
                return false;
            }
            try {
                return link(worker).holds(key);
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        public void release(String worker, String key) {
            if (worker == null || com.superagent.core.workspace.WorkspaceRef.LOCAL.equals(worker)) {
                return;
            }
            try {
                link(worker).release(key);
            } catch (IOException e) {
                // not connected: it goes on there (or ends with the grace); nothing waits on it here anyway
            }
        }
    }

    final class Files implements WorkspaceFiles {
        private WorkspaceFiles on(WorkspaceRef ws) throws IOException {
            if (ws != null && !ws.isLocal()) {
                return new RemoteWorkspaceFiles(link(ws.worker()), transfers);
            }
            throw notHere("读写工作区 " + (ws == null ? "" : ws.root()));
        }

        @Override public void ensure(WorkspaceRef ws) throws IOException { on(ws).ensure(ws); }
        @Override public Optional<Entry> stat(WorkspaceRef ws, String path) throws IOException { return on(ws).stat(ws, path); }
        @Override public List<String> list(WorkspaceRef ws, String dir) throws IOException { return on(ws).list(ws, dir); }
        @Override public InputStream open(WorkspaceRef ws, String path) throws IOException { return on(ws).open(ws, path); }
        @Override public byte[] read(WorkspaceRef ws, String path) throws IOException { return on(ws).read(ws, path); }
        @Override public void write(WorkspaceRef ws, String path, InputStream content) throws IOException {
            on(ws).write(ws, path, content);
        }
        @Override public String place(WorkspaceRef ws, String dir, String name, InputStream content) throws IOException {
            return on(ws).place(ws, dir, name, content);
        }
        @Override public void mkdirs(WorkspaceRef ws, String dir) throws IOException { on(ws).mkdirs(ws, dir); }
        @Override public Optional<String> realPath(WorkspaceRef ws, String path) throws IOException {
            return on(ws).realPath(ws, path);
        }
        @Override public void delete(WorkspaceRef ws, String path) throws IOException { on(ws).delete(ws, path); }
    }
}
