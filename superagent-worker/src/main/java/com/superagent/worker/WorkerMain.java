package com.superagent.worker;

import com.superagent.runtime.cli.CliHomes;
import com.superagent.runtime.cli.CliPaths;
import com.superagent.runtime.process.LocalProcessLauncher;
import com.superagent.runtime.sandbox.RunSandbox;
import com.superagent.runtime.workspace.LocalWorkspaceFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/**
 * Starts a Worker:
 * <pre>
 *   SUPERAGENT_WORKER_TOKEN=lwr_… java -jar superagent-worker.jar --server https://superagent.example.com \
 *       [--name build-01] [--labels gpu,linux] [--data-dir ./data] [--sandbox auto|bwrap|docker|gvisor|microvm|k8s|wsl|off]
 *       [--capacity N] [--cli-login-all-companies false|true] [--workspace-keep-days 14] [--exit-with PID]
 *       [--allowed-dirs DIR;DIR] [--log-file FILE] [--autostart on|off] [--auto-update true|false]
 * </pre>
 * {@code --allowed-dirs} is {@code SUPERAGENT_ALLOWED_DIRS} on the command line; {@code --autostart} (Windows) see
 * {@link Autostart}.
 * The control plane's address may come from {@code SUPERAGENT_CONTROL_URL} instead of {@code --server}.
 * The platform's registration token is needed the first time only: registered, the Worker keeps the credential it was
 * given in {@code <data-dir>/credential} and connects with that. The token comes from the environment, never the
 * command line (which every user of the machine can list). It's a shared Worker: every company's runs may come here,
 * each in its own directories, and with its own CLI config: the machine's own logins ({@code ~/.claude} …) are the
 * operator's, used by every company only with {@code --cli-login-all-companies true} (a machine one person uses alone).
 * The control plane's embedded Worker is given a credential for this start in {@code SUPERAGENT_WORKER_CREDENTIAL}
 * (kept in memory only), and {@code --exit-with} the control plane's pid, so it never outlives it.
 */
public final class WorkerMain {

    private static final Logger log = LoggerFactory.getLogger(WorkerMain.class);

    private WorkerMain() {
    }

    record Options(String server, String name, List<String> labels, Path dataDir, String sandbox,
                   int capacity, boolean cliLoginAllCompanies, long exitWith, Duration workspaceKeep,
                   String allowedDirs, Path logFile, String autostart, boolean autoUpdate) {
    }

    public static void main(String[] args) throws Exception {
        if (args.length >= 4 && SelfUpdate.FINISH.equals(args[0])) {
            SelfUpdate.finishOrExit(args); // the new program, putting itself in place of the one that fetched it
            return;
        }
        Options o = options(args);
        if (o.logFile() != null) {
            Autostart.logTo(o.logFile());
        }
        if (o.autostart() != null) {
            Autostart.apply(o.autostart(), o);
            return;
        }
        String given = System.getenv("SUPERAGENT_WORKER_CREDENTIAL");
        java.nio.channels.FileLock alone = given == null ? Autostart.single(o.dataDir()) : null;
        if (given == null && alone == null) {
            log.info("a Worker already runs on {}: this one stops", o.dataDir());
            return;
        }
        // A worker node of the cluster (docs/prd/superagent-cluster.html §4): trusted by the deployment's cluster secret,
        // no registration token; its record is node-<SUPERAGENT_NODE_ID, default the host name>.
        String clusterSecret = System.getenv("SUPERAGENT_CLUSTER_SECRET");
        boolean clusterNode = (given == null || given.isBlank()) && clusterSecret != null && !clusterSecret.isBlank();
        WorkerCredential credential = given != null && !given.isBlank() ? WorkerCredential.of(given.strip())
                : clusterNode ? WorkerCredential.of("cluster:" + nodeId() + ":" + clusterSecret.strip())
                : WorkerCredential.load(o.dataDir().resolve("credential"), System.getenv("SUPERAGENT_WORKER_TOKEN"));
        RunSandbox.start(o.sandbox(), o.dataDir());
        // An employee's own computer (started with their personal Worker token): runs stay where its owner allows, and it says when idle.
        boolean personal = given == null && PersonalMachine.personal(o.dataDir(), System.getenv("SUPERAGENT_WORKER_TOKEN"));
        // ...and runs on the account its CLIs are signed in to there, never a company's (v0.4 §7): the machine's own logins.
        new CliHomes(o.dataDir().resolve("cli-home").toString(), o.cliLoginAllCompanies() || personal);
        CliPaths cliPaths = new CliPaths(o.dataDir().resolve("runtime/node").toString());
        // Plain http/ws to a router carries the credential (the cluster secret, for a worker node) in clear: only when
        // the operator says the network is trusted (SUPERAGENT_CLUSTER_ALLOW_PLAIN=true); otherwise https/wss.
        boolean plain = "true".equalsIgnoreCase(System.getenv("SUPERAGENT_CLUSTER_ALLOW_PLAIN"));
        java.net.URI server = WorkerClient.endpoint(o.server(), plain);
        WorkerHttp http = new WorkerHttp(server, credential);
        LocalWorkspaceFiles workspaceFiles = new LocalWorkspaceFiles();
        FilesMcp filesMcp = new FilesMcp(http, workspaceFiles);
        java.nio.file.Path workspaces = o.dataDir().resolve("workspaces");
        java.nio.file.Path dirsFile = PersonalMachine.allowedDirsFile(o.dataDir());
        java.util.function.Supplier<List<java.nio.file.Path>> allowedNow = () -> {
            List<java.nio.file.Path> all = new java.util.ArrayList<>(List.of(workspaces.toAbsolutePath().normalize()));
            all.addAll(PersonalMachine.allowedDirs(o.allowedDirs()));
            PersonalMachine.allowedDirsIn(dirsFile).stream().filter(d -> !all.contains(d)).forEach(all::add);
            return List.copyOf(all);
        };
        if (personal) {
            PersonalMachine.offerAllowedDirsFile(dirsFile);
        }
        List<java.nio.file.Path> allowed = allowedNow.get();
        java.time.Duration idleAfter = PersonalMachine.idleAfter(System.getenv("SUPERAGENT_IDLE_MINUTES"));
        java.util.Map<String, Object> info = new java.util.LinkedHashMap<>(MachineReport.of(o, cliPaths));
        if (personal) {
            PersonalMachine.announce(allowed);
            info.put("allowedDirs", allowed.stream().map(Object::toString).toList());
            info.put("allowedDirsFile", dirsFile.toAbsolutePath().toString());
            info.put("idleKnown", PersonalMachine.idle(idleAfter) != null);
        }
        // Replaces itself with the program the control plane carries, if it runs from one; never the control plane's own
        // embedded Worker (started with its credential), which comes and goes with that server.
        java.nio.file.Path program = o.autoUpdate() && given == null && o.exitWith() == 0 ? SelfUpdate.runningJar().orElse(null) : null;
        if (program != null) {
            SelfUpdate.sweep(o.dataDir(), program);
            String build = SelfUpdate.build(program);
            if (build != null) {
                info.put("build", build);
            }
        }
        // One connection per router of the cluster (docs/prd/superagent-cluster.html §6), each its own session: a run's
        // calls go back to the router that started it. A single router is the plain setup; an employee's own computer
        // stays on the one it was given.
        java.util.concurrent.atomic.AtomicReference<RouterConnections> all = new java.util.concurrent.atomic.AtomicReference<>();
        // The model gateway (12-06): keys are asked for per call, of the router that started the run. Not on an
        // employee's own computer, whose runs use its own sign-ins (v0.4 §7).
        com.superagent.worker.gateway.AskedKeys keys = new com.superagent.worker.gateway.AskedKeys(
                () -> all.get() == null ? List.of() : all.get().routers());
        com.superagent.worker.gateway.ModelGateway gateway = personal ? null : com.superagent.worker.gateway.ModelGateway.start(keys);
        egress(personal, o.server(), filesMcp, gateway, m -> {
            RouterConnections r = all.get();
            if (r != null) {
                r.tell(m);
            }
        });
        // An employee's own computer has the one session; its allowed directories are re-read while it runs.
        java.util.concurrent.atomic.AtomicReference<WorkerSession> made = new java.util.concurrent.atomic.AtomicReference<>();
        RouterConnections routers = new RouterConnections(credential, (to, toHttp, current) ->
                new WorkerClient(to, credential, o.name(), o.labels(), info, () -> {
                    WorkerSession session = new WorkerSession(new LocalProcessLauncher(cliPaths), workspaceFiles);
                    session.http(toHttp);
                    session.filesMcp(filesMcp);
                    session.sandboxes(com.superagent.runtime.sandbox.RunSandbox::persisting);
                    if (gateway != null) {
                        session.gateway(gateway.address(), keys);
                    }
                    session.workspaces(workspaces);
                    session.workspaceCap(WorkspaceCap.fromEnv(System.getenv(WorkspaceCap.ENV)));
                    session.spools(o.dataDir().resolve("spool"));
                    if (personal) {
                        session.confineTo(allowed);
                        session.idleWith(() -> PersonalMachine.idle(idleAfter));
                        made.set(session);
                    }
                    current.set(session);
                    return session;
                }), plain);
        all.set(routers);
        WorkerClient client = (WorkerClient) routers.add(o.server(), false).client;
        for (String extra : routerUrls(System.getenv("SUPERAGENT_ROUTER_URLS"))) {
            routers.add(extra, true);
        }
        if (!personal) {
            routers.discoverEvery(30);
        }
        SelfUpdate update = new SelfUpdate(program, o.dataDir(), args, http, routers::running, routers::close);
        client.onUpdate(update::offer);
        if (personal) {
            watchAllowedDirs(allowedNow, allowed, info, made, client);
        }
        sweepScratch(new ScratchSweeper(workspaces, o.workspaceKeep(), routers::inUse));
        CountDownLatch stop = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            routers.close();
            stop.countDown();
        }));
        if (o.exitWith() > 0) {
            ProcessHandle.of(o.exitWith()).ifPresentOrElse(
                    parent -> parent.onExit().thenRun(() -> {
                        log.info("the control plane ({}) is gone: stopping", o.exitWith());
                        System.exit(0); // the shutdown hook ends the runs
                    }),
                    () -> System.exit(0));
        }
        log.info("SuperAgent Worker {} ({}) connecting to {}", MachineReport.version(), o.name(), o.server());
        retryModelLists(info, cliPaths, routers);
        client.start();
        if (!client.awaitRegistered(Duration.ofSeconds(30))) {
            log.warn("not registered yet with {}: still trying", o.server());
        }
        stop.await();
        if (alone != null) {
            alone.release(); // held to here: one Worker per data directory while it runs
        }
    }

    /**
     * The way out of this Worker's runs (12-06 §6.3): the egress proxy, and the Worker's own ports they may reach. An
     * employee's own computer keeps its own network as it is; only in a container, which has no network of its own,
     * do its runs go through the proxy, which lets them anywhere.
     */
    private static void egress(boolean personal, String controlUrl, FilesMcp filesMcp,
                               com.superagent.worker.gateway.ModelGateway gateway,
                               java.util.function.Consumer<com.superagent.worker.protocol.Message> tell)
            throws java.io.IOException {
        // A container has no network of its own, so a Worker that can run Docker-level sandboxes needs the way out;
        // an employee's own computer keeps its own network unless it runs runs in containers.
        boolean container = RunSandbox.supported().stream()
                .anyMatch(l -> com.superagent.core.worker.IsolationLevel.rank(l) >= com.superagent.core.worker.IsolationLevel.rank(com.superagent.core.worker.IsolationLevel.DOCKER));
        if (personal && !container) {
            return;
        }
        com.superagent.worker.egress.EgressPolicy policy = personal ? com.superagent.worker.egress.EgressPolicy.of("*", null)
                : com.superagent.worker.egress.EgressPolicy.of(System.getenv("SUPERAGENT_EGRESS_ALLOW"), controlUrl);
        com.superagent.runtime.sandbox.RunSandbox.egressOpen(policy.open());
        com.superagent.worker.egress.EgressProxy proxy = com.superagent.worker.egress.EgressProxy.start(policy,
                (run, host) -> tell.accept(new com.superagent.worker.protocol.Message.EgressRefused(run, host)));
        java.util.Set<Integer> ports = new java.util.HashSet<>(List.of(proxy.port(), filesMcp.port()));
        if (gateway != null) {
            ports.add(java.net.URI.create(gateway.address()).getPort());
        }
        com.superagent.runtime.sandbox.Sandbox.Egress e = new com.superagent.runtime.sandbox.Sandbox.Egress(proxy.address(), ports);
        for (com.superagent.runtime.sandbox.Sandbox sandbox : RunSandbox.all()) {
            sandbox.egress(e);
        }
        // Per security domain: each domain gets its own proxy (its own policy) and its own bridge socket.
        java.util.Map<String, com.superagent.worker.egress.EgressPolicy> domainPolicies =
                com.superagent.worker.egress.EgressDomains.parse(System.getenv("SUPERAGENT_EGRESS_DOMAINS"), controlUrl,
                        personal);
        if (!domainPolicies.isEmpty()) {
            com.superagent.worker.egress.EgressDomains domains = com.superagent.worker.egress.EgressDomains.start(
                    domainPolicies, (run, host) -> tell.accept(
                            new com.superagent.worker.protocol.Message.EgressRefused(run, host)));
            for (java.util.Map.Entry<String, com.superagent.worker.egress.EgressProxy> dp : domains.proxies().entrySet()) {
                java.util.Set<Integer> domainPorts = new java.util.HashSet<>(ports);
                domainPorts.add(dp.getValue().port());
                com.superagent.runtime.sandbox.Sandbox.Egress de =
                        new com.superagent.runtime.sandbox.Sandbox.Egress(dp.getValue().address(), domainPorts);
                for (com.superagent.runtime.sandbox.Sandbox sandbox : RunSandbox.all()) {
                    sandbox.domainEgress(dp.getKey(), de);
                }
            }
        }
    }

    /** This machine as a node of the cluster: SUPERAGENT_NODE_ID, else its host name. */
    static String nodeId() {
        String id = System.getenv("SUPERAGENT_NODE_ID");
        if (id != null && !id.isBlank()) {
            return id.strip();
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (java.net.UnknownHostException e) {
            return "worker";
        }
    }

    /** SUPERAGENT_ROUTER_URLS: more routers to connect to from the start, comma or space separated. */
    static List<String> routerUrls(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split("[,\\s]+")).map(String::strip).filter(u -> !u.isEmpty()).toList();
    }

    /** Hourly, from a minute after the start; a sweep that fails is tried again the next hour. */
    private static void sweepScratch(ScratchSweeper sweeper) {
        java.util.concurrent.ScheduledExecutorService timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "scratch-sweeper");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(() -> {
            try {
                sweeper.sweep();
            } catch (RuntimeException e) {
                log.warn("scratch sweep failed: {}", e.toString()); // a background loop: thrown, it would stop for good
            }
        }, 1, 60, java.util.concurrent.TimeUnit.MINUTES);
    }

    static Options options(String[] args) throws Exception {
        return options(args, System.getenv("SUPERAGENT_CONTROL_URL"));
    }

    /**
     * Its owner adds a directory by editing the allowed-directories file on the computer: checked every few seconds, a
     * change applies to the next runs and is registered again, so the control plane offers it too. Runs go on.
     */
    private static void watchAllowedDirs(java.util.function.Supplier<List<java.nio.file.Path>> now,
                                         List<java.nio.file.Path> initial, java.util.Map<String, Object> info,
                                         java.util.concurrent.atomic.AtomicReference<WorkerSession> session,
                                         WorkerClient client) {
        java.util.concurrent.atomic.AtomicReference<List<java.nio.file.Path>> last = new java.util.concurrent.atomic.AtomicReference<>(initial);
        java.util.concurrent.ScheduledExecutorService watch = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "allowed-dirs");
            t.setDaemon(true);
            return t;
        });
        watch.scheduleWithFixedDelay(() -> {
            List<java.nio.file.Path> dirs = now.get();
            if (dirs.equals(last.getAndSet(dirs))) {
                return;
            }
            PersonalMachine.announce(dirs);
            WorkerSession s = session.get();
            if (s != null) {
                s.confineTo(dirs);
            }
            info.put("allowedDirs", dirs.stream().map(Object::toString).toList());
            client.reregister("its allowed directories changed");
        }, 5, 5, java.util.concurrent.TimeUnit.SECONDS);
    }

    /**
     * A CLI whose model list didn't come at start (a slow sign-in, a busy machine, a virus scan) is asked again after
     * 1, 3, 10 and 30 minutes; once it lists them they are registered again, so the model picker offers them. Runs go on.
     */
    @SuppressWarnings("unchecked")
    private static void retryModelLists(java.util.Map<String, Object> info, CliPaths cliPaths, RouterConnections routers) {
        java.util.concurrent.ScheduledExecutorService retry = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "model-lists");
            t.setDaemon(true);
            return t;
        });
        for (long minutes : new long[] {1, 3, 10, 30}) {
            retry.schedule(() -> {
                Map<String, List<String>> have = info.get("models") instanceof Map<?, ?> m
                        ? (Map<String, List<String>>) m : Map.of();
                if (!MachineReport.missesModels(info.get("clis"), have)) {
                    return;
                }
                MachineReport.relist(cliPaths, have).ifPresent(all -> {
                    info.put("models", all);
                    routers.links().forEach(l -> l.client.reregister("its CLIs' model lists came"));
                });
            }, minutes, java.util.concurrent.TimeUnit.MINUTES);
        }
        retry.schedule(retry::shutdown, 31, java.util.concurrent.TimeUnit.MINUTES);
    }

    /** {@code controlUrl}: the control plane's address from the environment (v0.4 §10), unless --server says one. */
    static Options options(String[] args, String controlUrl) throws Exception {
        String server = controlUrl == null || controlUrl.isBlank() ? null : controlUrl.strip(), name = InetAddress.getLocalHost().getHostName(), sandbox = "auto";
        int capacity = 0;
        boolean allCompanies = false;
        long exitWith = 0;
        String allowedDirs = System.getenv("SUPERAGENT_ALLOWED_DIRS"), autostart = null;
        boolean autoUpdate = true;
        Path logFile = null;
        long keepDays = ScratchSweeper.EMPLOYEE_MIN.toDays();
        List<String> labels = List.of();
        Path data = Path.of("data");
        for (int i = 0; i + 1 < args.length; i += 2) {
            String v = args[i + 1];
            switch (args[i]) {
                case "--server" -> server = v;
                case "--name" -> name = v;
                case "--labels" -> labels = Arrays.stream(v.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
                case "--data-dir" -> data = Path.of(v);
                case "--sandbox" -> sandbox = v;
                case "--capacity" -> capacity = Integer.parseInt(v);
                case "--cli-login-all-companies" -> allCompanies = Boolean.parseBoolean(v);
                case "--exit-with" -> exitWith = Long.parseLong(v);
                case "--workspace-keep-days" -> keepDays = Long.parseLong(v);
                case "--allowed-dirs" -> allowedDirs = v;
                case "--log-file" -> logFile = Path.of(v).toAbsolutePath().normalize();
                case "--autostart" -> autostart = v.strip().toLowerCase(java.util.Locale.ROOT);
                case "--auto-update" -> autoUpdate = Boolean.parseBoolean(v);
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        if (args.length % 2 != 0) {
            throw new IllegalArgumentException("every option takes a value: " + args[args.length - 1]);
        }
        if (server == null) {
            throw new IllegalArgumentException("the control plane's address is required: --server or SUPERAGENT_CONTROL_URL");
        }
        return new Options(server, name, labels, data.toAbsolutePath().normalize(), sandbox, capacity,
                allCompanies, exitWith, Duration.ofDays(keepDays), allowedDirs, logFile, autostart, autoUpdate);
    }
}
