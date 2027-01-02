package com.superagent.worker.hub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.error.BusyException;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.workspace.WorkspaceRef;
import com.superagent.core.worker.Worker;
import com.superagent.core.worker.WorkerStore;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Which Worker a new workspace goes on: the control plane runs nothing itself (v0.4 §2), so always one of the
 * platform's Workers (any company's runs may go there, each under its own directory), none being an error. A Worker can
 * take it when it's connected, not draining, reports a place for workspaces and (when it says which) has the CLI the
 * run needs; of those, ones not busy with another company first (unless none is: v0.4 §5, a Worker without strong
 * isolation runs one company at a time), then the employee's preferred one when it has room (its CLI conversations are
 * still there), otherwise the one with the most room left, which becomes their preferred one.
 */
@Service
public class WorkspacePlacement implements com.superagent.core.worker.CliMachines {

    /** In a Worker's reported info: the protocol it speaks, "major.minor". */
    static final String PROTOCOL = "protocol";
    /** In a Worker's reported info: what may be asked of it beyond the basics. */
    static final String CAPABILITIES = "capabilities";
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(WorkspacePlacement.class);
    private final java.util.Set<String> warnedOld = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WorkerStore workers;
    private final WorkerRegistry registry;
    /**
     * Directories on this server's disk the built-in Worker may run code from (single-machine installs): the operator
     * lists them; none listed, the machine's own disk is allowed whole, which is what running on the control plane
     * itself means (v0.4 §7, the default install). Set them to confine it: any employee could otherwise point a task
     * at the server's own files, which a shared deployment shouldn't allow.
     */
    private final java.util.List<String> localRoots;
    private volatile boolean warnedUnconfined;

    public WorkspacePlacement(WorkerStore workers, WorkerRegistry registry) {
        this(workers, registry, "");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspacePlacement(WorkerStore workers, WorkerRegistry registry,
                              @org.springframework.beans.factory.annotation.Value("${superagent.worker.local.roots:}")
                              String roots) {
        this.workers = workers;
        this.registry = registry;
        this.localRoots = java.util.Arrays.stream((roots == null ? "" : roots).split("[,;]"))
                .map(String::strip).filter(r -> !r.isEmpty()).toList();
    }

    private com.superagent.core.worker.WorkerPreferenceStore preferences; // null in tests: none kept
    private WorkerRoom workerRoom; // null in tests: only what runs there counts
    private PersonalWorkerSettings personal; // null in tests: no company allows personal Workers
    private IsolationSettings isolation; // null in tests: no expected level
    /**
     * Persistent sandboxes; resolved lazily because SandboxService itself asks this placement which Worker can run
     * one (a constructor cycle otherwise). Null in tests: no persistent sandboxes.
     */
    private org.springframework.beans.factory.ObjectProvider<SandboxService> sandboxes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSandboxes(org.springframework.beans.factory.ObjectProvider<SandboxService> sandboxes) {
        this.sandboxes = sandboxes;
    }

    private SandboxService sandboxService() {
        return sandboxes == null ? null : sandboxes.getIfAvailable();
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setIsolation(IsolationSettings isolation) {
        this.isolation = isolation;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPersonal(PersonalWorkerSettings personal) {
        this.personal = personal;
    }

    private org.springframework.beans.factory.ObjectProvider<RunLocations> runLocations; // null in tests: all in the cloud

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRunLocations(org.springframework.beans.factory.ObjectProvider<RunLocations> runLocations) {
        this.runLocations = runLocations;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWorkerRoom(WorkerRoom workerRoom) {
        this.workerRoom = workerRoom;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPreferences(com.superagent.core.worker.WorkerPreferenceStore preferences) {
        this.preferences = preferences;
    }

    /** {@link #place(String, String, String, String)} for no one in particular (the platform's own work). */
    public String place(String area, String id, String cli) {
        return place(area, id, cli, null);
    }

    /**
     * Where a new workspace {@code id} goes, as the text tasks and conversations keep: on a Worker that can run
     * {@code cli} (null: any), under employee {@code user}'s own directory there (v0.4 §3: one per employee and
     * Worker), {@code <the Worker's workspaces>/<company>/<employee>/<area>/<id>}; with no employee (null: no
     * preference either) {@code <company>/<area>/<id>}.
     */
    public String place(String area, String id, String cli, String user) {
        return place(area, id, cli, user, com.superagent.core.worker.WorkerPreferenceStore.CLOUD);
    }

    /**
     * {@link #place(String, String, String, String)} where {@code runOn} says: the platform's Workers ({@code cloud}), or
     * {@code user}'s own computer ({@code my_computer}, v0.4 §5): only a personal Worker of theirs, never anyone else's
     * nor the platform's; none of theirs online that can: a {@link BusyException} saying so.
     */
    public String place(String area, String id, String cli, String user, String runOn) {
        boolean mine = com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER.equals(runOn);
        if (mine && user == null) {
            throw new IllegalArgumentException("only an employee's own work runs on their computer");
        }
        if (!mine && user != null && sandboxService() != null && strongIsolation()) {
            return sandboxPlace(null, area, id, user);
        }
        List<Worker> theirsAll = mine ? theirs(user, cli, false) : List.of();
        List<Worker> theirs = mine ? theirsAll.stream().filter(this::meetsIsolation).toList() : List.of();
        if (mine && theirs.isEmpty()) {
            theirs = localWorker(cli).map(List::of).orElseGet(List::of); // this machine, when it takes work
        }
        List<Worker> free = theirs.stream().filter(w -> !busyWithItsOwner(w)).toList();
        boolean noMachine = theirs.isEmpty();
        String refused = mine ? isolationRefused(theirsAll) : isolationRefused(candidates(cli, false));
        Worker best = (mine ? choose(free, user, runOn) : choose(candidates(cli), user, runOn))
                .orElseThrow(() -> mine
                        ? (refused != null && noMachine ? new BusyException(refused)
                                : new MyComputerOfflineException(noMachine ? unavailable(cli) : IN_USE))
                        : new BusyException(refused != null ? refused : noWorker(cli == null ? "" : " " + cli)));
        String base = workspacesOf(best);
        String company = base + "/" + TenantContext.require() + "/";
        return new WorkspaceRef(best.id(), company + (user == null ? "" : person(user) + "/") + area + "/" + id).text();
    }

    /**
     * {@link #place(String, String, String, String)} for a project's work: its workspace goes in the project's own
     * sandbox when the deployment runs strong isolation; otherwise as any other work.
     */
    public String placeInProject(String projectId, String area, String id, String cli, String user, String runOn) {
        boolean mine = com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER.equals(runOn);
        if (!mine && projectId != null && sandboxService() != null && strongIsolation()) {
            return sandboxPlace(projectId, area, id, user);
        }
        return place(area, id, cli, user, runOn);
    }

    /** A workspace under the employee's personal sandbox (or the project's, when {@code projectId} is given). */
    private String sandboxPlace(String projectId, String area, String id, String user) {
        try {
            SandboxService sb = sandboxService();
            if (sb == null) {
                throw new BusyException("没有可用的常驻沙箱服务");
            }
            WorkspaceRef base = projectId == null ? sb.personalWorkspace(user)
                    : sb.projectWorkspace(projectId);
            return new WorkspaceRef(base.worker(), base.root() + "/" + area + "/" + id).text();
        } catch (java.io.IOException e) {
            throw new BusyException("常驻沙箱没有就绪：" + e.getMessage());
        }
    }

    private static final java.util.regex.Pattern PLAIN = java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /**
     * An employee's directory name: their username when it's a plain name, else one made from it (any character may be
     * in a username; a path takes only some). The same employee always gets the same one.
     */
    public static String person(String user) {
        if (PLAIN.matcher(user).matches() && !user.contains("..")) {
            return user;
        }
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(user.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "u-" + java.util.HexFormat.of().formatHex(h, 0, 8);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * {@code user}'s own computers in this company that can take a run of {@code cli} now: connected, not draining or
     * removed, reporting a place for workspaces and (when it says which) the CLI; none while the company doesn't allow
     * personal Workers.
     */
    private List<Worker> theirs(String user, String cli) {
        return theirs(user, cli, true);
    }

    /** @param applyIsolation: false leaves out nothing for the isolation policy (to say why none is left). */
    private List<Worker> theirs(String user, String cli, boolean applyIsolation) {
        if (personal == null || !personal.allowed()) {
            return List.of();
        }
        String company = TenantContext.require();
        return registry.online().stream()
                .map(workers::find).flatMap(Optional::stream)
                .filter(Worker::personal)
                .filter(w -> company.equals(w.companyId()) && user.equals(w.ownerId()))
                .filter(WorkspacePlacement::takesWork)
                .filter(w -> !reported(w).path("workspaces").asText().isBlank())
                .filter(w -> cli == null || !reported(w).has("clis") || has(reported(w).path("clis"), cli))
                .filter(w -> !applyIsolation || meetsIsolation(w))
                .toList();
    }

    /**
     * The runners (catalog keys: claude, qoder, …) whose programs {@code user}'s own computers online now have: what
     * can run there on their own sign-in, whether or not the company has a key for it.
     */
    public List<String> runnersOnTheirComputer(String user) {
        // Only their own computers: this server's CLIs are signed in as whoever runs the server, not as this employee,
        // and a run with one of them would be refused (its workspace is on no one's own computer).
        return runnersOn(theirs(user, null));
    }

    private static List<String> runnersOn(List<Worker> theirs) {
        return com.superagent.core.provider.ProviderCatalog.all().stream()
                .filter(com.superagent.core.provider.ProviderCatalog.Entry::supported)
                .map(com.superagent.core.provider.ProviderCatalog.Entry::key)
                .filter(key -> theirs.stream().anyMatch(w -> has(reported(w).path("clis"), key)))
                .toList();
    }

    /** The workspace is on an employee's computer set to take work only while idle, and it isn't idle now. */
    public boolean heldByItsOwner(String workspace) {
        WorkspaceRef ws = WorkspaceRef.of(workspace);
        return ws != null && !ws.isLocal() && workers.find(ws.worker()).filter(Worker::personal).map(this::busyWithItsOwner)
                .orElse(false);
    }

    static final String IN_USE = "你的电脑正在使用中（设了只在空闲时接活）：等它空闲，或改到云端执行";

    /** Set to take work only while idle, and not idle now (or it can't tell): passed over (v0.4 §7). */
    private boolean busyWithItsOwner(Worker w) {
        return WorkerService.options(workers, w.id()).idleOnly()
                && !Boolean.TRUE.equals(registry.lastBeat(w.id()).map(com.superagent.worker.protocol.Message.Heartbeat::idle).orElse(null));
    }

    /** Whether {@code user} has a computer of their own online that takes work now. */
    public boolean theirComputerOnline(String user) {
        return user != null && !theirs(user, null).isEmpty();
    }

    /** The message for a run set to the employee's own computer when none of theirs is online. */
    public static String notOnline(String cli) {
        return "你的电脑不在线" + (cli == null ? "" : "（或没装 " + cli + "）") + "：打开电脑上的 Worker，或改到云端执行";
    }

    /** Whether this machine's own Worker may take work (the company's switch). */
    private boolean localAllowed() {
        return personal != null && personal.localAllowed();
    }

    /**
     * The Worker this server runs on, when the company lets this machine take work: a single-machine install runs
     * everything here, including repositories on this machine's disk.
     */
    private Optional<Worker> localWorker(String cli) {
        if (!localAllowed() || !registry.online().contains(WorkerService.embeddedId())) {
            return Optional.empty();
        }
        return workers.find(WorkerService.embeddedId()).filter(WorkspacePlacement::takesWork)
                .filter(this::meetsIsolation)
                .filter(w -> !reported(w).path("workspaces").asText().isBlank())
                .filter(w -> cli == null || !reported(w).has("clis") || has(reported(w).path("clis"), cli));
    }

    /** Why a run set to this machine can't go anywhere: the machine is off, or its execution is turned off. */
    private String unavailable(String cli) {
        return localAllowed() ? notOnline(cli)
                : "这台机器上的执行已关闭（系统设置 → 执行机器），也没有别的 Worker 在线：打开「本机执行」，或接入一台 Worker";
    }

    private static String noWorker(String what) {
        return "没有在线的执行机器能跑" + what + "：请在「执行机器」页接入一台，或检查内置 Worker 是否在运行";
    }

    /** A Worker chosen for a coding task: where its clones and worktrees go (text naming it), and its name. */
    public record CodeMachine(String worker, String workRoot, String name, List<String> codeRoots) {
        public CodeMachine(String worker, String workRoot, String name) {
            this(worker, workRoot, name, List.of());
        }
    }

    /**
     * The Worker a coding task's code goes on: one that can run {@code cli} and git. A repository on a machine's own
     * disk ({@code localPath}) isn't on a shared Worker (v0.4 §8): refused.
     */
    public CodeMachine forCode(String localPath, String cli) {
        return forCode(localPath, cli, null);
    }

    /** {@link #forCode(String, String)} for employee {@code user}: their preferred Worker when it has room. */
    public CodeMachine forCode(String localPath, String cli, String user) {
        return forCode(localPath, cli, user, null);
    }

    /**
     * {@link #forCode(String, String, String)} where {@code runOn} says. On {@code user}'s own computer (v0.4 §8) the code
     * goes on theirs: a clone in its workspaces, or their own repository at {@code localPath}, which must be in a
     * directory they let agents use (those are the code directories there). A repository on a computer is only
     * reached there: on the platform's Workers it's refused.
     */
    public CodeMachine forCode(String localPath, String cli, String user, String runOn) {
        if (com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER.equals(runOn)) {
            return onTheirComputer(localPath, cli, user);
        }
        if (localPath != null) {
            throw new IllegalArgumentException("本机仓库只能在「我的电脑」上做：把执行位置改成「我的电脑」，或给 git 仓库地址（https://…）");
        }
        String company = TenantContext.require();
        List<Worker> allAble = registry.online().stream()
                .map(workers::find).flatMap(Optional::stream)
                .filter(WorkspacePlacement::takesWork)
                .filter(x -> !x.personal()) // an employee's own computer takes only what's sent to it (v0.4 §5)
                .filter(x -> !WorkerService.embeddedId().equals(x.id()) || localAllowed()) // this machine's Worker, while it may take work
                .filter(x -> !reported(x).path("workspaces").asText().isBlank())
                .filter(x -> cli == null || !reported(x).has("clis") || has(reported(x).path("clis"), cli))
                .filter(x -> !reported(x).has("clis") || has(reported(x).path("clis"), "git"))
                .toList();
        List<Worker> able = allAble.stream().filter(this::meetsIsolation).toList();
        Worker w = choose(able, user).orElseThrow(() -> {
            String why = isolationRefused(allAble);
            return new BusyException(why != null ? why : noWorker("这个编码任务"));
        });
        String base = workspacesOf(w) + "/" + company;
        return new CodeMachine(w.id(), new WorkspaceRef(w.id(), base).text(), w.name());
    }

    private CodeMachine onTheirComputer(String localPath, String cli, String user) {
        if (user == null) {
            throw new IllegalArgumentException("only an employee's own work runs on their computer");
        }
        List<Worker> theirs = theirs(user, cli).stream()
                .filter(x -> !reported(x).has("clis") || has(reported(x).path("clis"), "git")).toList();
        if (theirs.isEmpty()) {
            // No computer of theirs: this machine's own Worker, when the company lets it take work (single-machine installs).
            theirs = localWorker(cli).filter(x -> !reported(x).has("clis") || has(reported(x).path("clis"), "git"))
                    .map(List::of).orElseGet(List::of);
        }
        List<Worker> able = theirs;
        Worker w = choose(able, user, com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER)
                .orElseThrow(() -> new MyComputerOfflineException(unavailable(cli)));
        List<String> allowed = new java.util.ArrayList<>();
        reported(w).path("allowedDirs").forEach(d -> allowed.add(d.asText()));
        // This machine's own Worker: the path is on its disk already, so there is no allowed-dirs list to check.
        boolean local = WorkerService.embeddedId().equals(w.id());
        if (localPath != null && local) {
            // This machine: under the directories the operator listed, resolved through symlinks first. None listed
            // (a single-machine install, which is the default): anywhere on its disk — said out loud once, because
            // that includes the server's own files.
            if (localRoots.isEmpty() && !warnedUnconfined) {
                warnedUnconfined = true;
                log.warn("superagent.worker.local.roots isn't set: runs on this machine's own Worker may use any local "
                        + "repository path (first: {}). Set it to confine them to those directories.", localPath);
            }
            if (!localRoots.isEmpty() && !underLocalRoots(localPath)) {
                throw new IllegalArgumentException(localPath + " 不在本机允许 Agent 使用的目录里（"
                        + String.join("、", localRoots)
                        + "）：让管理员在启动参数 superagent.worker.local.roots 里加上它所在的目录，或改用 git 仓库地址");
            }
        } else if (localPath != null && allowed.stream().noneMatch(d -> within(localPath, d))) {
            throw new IllegalArgumentException(localPath + " 不在你电脑上允许 Agent 使用的目录里（"
                    + (allowed.isEmpty() ? "没有设" : String.join("、", allowed))
                    + "）：在电脑上启动 Worker 时用 SUPERAGENT_ALLOWED_DIRS 加上它所在的目录");
        }
        String base = workspacesOf(w) + "/" + TenantContext.require() + "/" + person(user);
        return new CodeMachine(w.id(), new WorkspaceRef(w.id(), base).text(), w.name(), local ? localRoots : List.copyOf(allowed));
    }

    /** Whether {@code path}, with symlinks resolved, is under one of the local roots this server may run code from. */
    private boolean underLocalRoots(String path) {
        try {
            java.nio.file.Path real = java.nio.file.Path.of(path).toRealPath();
            // Match code placement: an unset local roots list leaves this machine unconfined.
            if (localRoots.isEmpty()) return java.nio.file.Files.isDirectory(real);
            for (String root : localRoots) {
                try {
                    if (real.startsWith(java.nio.file.Path.of(root).toRealPath())) {
                        return true;
                    }
                } catch (java.io.IOException ignored) {
                    // a root that isn't there allows nothing
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            return false;
        }
        return false;
    }

    /**
     * {@code path} is {@code dir} or under it (as written; the repository's real place is checked on the machine).
     * A Windows path compares without case, as Windows does ({@code C:\Code} and {@code c:/code} are one place).
     */
    public static boolean within(String path, String dir) {
        String p = path.replace('\\', '/').replaceAll("/+$", ""), d = dir.replace('\\', '/').replaceAll("/+$", "");
        if (p.matches("(?i)^[a-z]:/.*|^[a-z]:$") || d.matches("(?i)^[a-z]:/.*|^[a-z]:$")) {
            p = p.toLowerCase(java.util.Locale.ROOT);
            d = d.toLowerCase(java.util.Locale.ROOT);
        }
        return p.equals(d) || p.startsWith(d + "/");
    }

    /**
     * The directories {@code user} lets agents use on the machine this workspace is on: this server's local roots
     * for the embedded Worker, a personal Worker's reported allowedDirs. That is the person's outer bound, not what a
     * given agent works on (the caller narrows it). The Worker's own workspaces root, which it reports among them, is
     * left out: under it are every other conversation's and task's workspaces on that computer.
     */
    public List<String> chatWriteDirs(String workspace, String user) {
        WorkspaceRef ws = WorkspaceRef.of(workspace);
        if (ws == null || ws.isLocal() || user == null) return List.of();
        if (WorkerService.embeddedId().equals(ws.worker())) {
            return localAllowed() ? List.copyOf(localRoots) : List.of();
        }
        Worker worker = workers.find(ws.worker()).orElse(null);
        // Only the person's own Worker (or this server's embedded one above): a shared Worker has no per-person boundary.
        if (worker == null || !worker.personal() || !user.equals(worker.ownerId())
                || !TenantContext.require().equals(worker.companyId())) {
            return List.of();
        }
        String workspaces = reported(worker).path("workspaces").asText("");
        List<String> dirs = new ArrayList<>();
        reported(worker).path("allowedDirs").forEach(d -> dirs.add(d.asText()));
        return dirs.stream().filter(d -> d != null && !d.isBlank())
                .filter(d -> !inWorkspaces(d, workspaces)).distinct().toList();
    }

    /**
     * {@code dir} is the Worker's workspaces root or under it. The Worker reports the root as it was given
     * ({@code --data-dir ./data}: relative) and its allowed directories absolute, so a relative root matches as a tail.
     */
    static boolean inWorkspaces(String dir, String workspaces) {
        if (workspaces == null || workspaces.isBlank()) {
            return false;
        }
        String root = workspaces.replace('\\', '/').replaceAll("^(\\./)+", "").replaceAll("/+$", "");
        if (root.startsWith("/") || root.matches("(?i)^[a-z]:.*")) {
            return within(dir, root);
        }
        String d = dir.replace('\\', '/').replaceAll("/+$", "");
        return d.endsWith("/" + root) || d.contains("/" + root + "/");
    }

    /** Where a check of {@code cli} runs: a Worker that can run it and its checks; empty: none can now. */
    @Override
    public Optional<String> forCli(String cli) {
        Optional<Worker> worker = pick(cli);
        if (worker.isPresent() && !has(reported(worker.get()).path(CAPABILITIES), com.superagent.worker.protocol.Capabilities.RUN_SCRATCH)) {
            // Its runs go there, so a check anywhere else would say nothing about them: none until it's upgraded.
            if (warnedOld.add(worker.get().id())) {
                log.warn("Worker {} ({}) can't run a check of a CLI (no {} capability, protocol {}): upgrade it",
                        worker.get().id(), worker.get().name(), com.superagent.worker.protocol.Capabilities.RUN_SCRATCH, reported(worker.get()).path(PROTOCOL).asText("?"));
            }
            return Optional.empty();
        }
        return worker.map(Worker::id);
    }

    /** {@code <its workspaces>/<company>/scratch} on the Worker a run of {@code cli} goes to. */
    @Override
    public Optional<String> scratchRoot(String cli) {
        return forCli(cli).map(machine -> {
            Worker w = workers.find(machine).orElseThrow(() -> new IllegalStateException("no such Worker: " + machine));
            String base = workspacesOf(w) + "/" + TenantContext.require() + "/scratch";
            return new WorkspaceRef(machine, base).text();
        });
    }

    @Override
    public Optional<Scratchspace> scratchFor(String user, String agentId, String cli) {
        Optional<Scratchspace> own = user == null ? Optional.empty() : ownScratch(user);
        RunLocations locations = runLocations == null ? null : runLocations.getIfAvailable();
        boolean mine = locations != null
                && com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER.equals(locations.forAgent(user, agentId));
        if (mine && own.isPresent()) {
            return own;
        }
        Optional<String> cloud = scratchRoot(cli);
        return cloud.isPresent() ? cloud.map(root -> new Scratchspace(root, null, List.of())) : own;
    }

    @Override
    public Optional<Scratchspace> ownScratchFor(String user) {
        return user == null ? Optional.empty() : ownScratch(user);
    }

    /** A scratch directory on {@code user}'s own computer that can take work now, and the CLIs it has. */
    private Optional<Scratchspace> ownScratch(String user) {
        List<Worker> free = theirs(user, null).stream().filter(w -> !busyWithItsOwner(w)).toList();
        return choose(free, user, com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER).map(w -> new Scratchspace(
                new WorkspaceRef(w.id(), workspacesOf(w) + "/" + TenantContext.require() + "/"
                        + person(user) + "/scratch").text(),
                user, runnersOn(List.of(w))));
    }

    @Override
    public boolean hasProgram(String worker, String program) {
        return registry.link(worker).isPresent()
                && workers.find(worker).map(w -> has(reported(w).path("programs"), program)).orElse(false);
    }

    /**
     * Whether a workspace a conversation or task already has may take its next run: on a Worker that's connected.
     * One on this server (from before the Workers) never may.
     */
    /**
     * Whether {@code workspace} is where {@code user}'s runs that go to {@code runOn} belong: on their own computer for
     * {@code my_computer}, on none of anyone's for the cloud. (Whether it can take runs now is {@link #usable}.)
     */
    public boolean fits(String workspace, String runOn, String user) {
        WorkspaceRef ws = WorkspaceRef.of(workspace);
        boolean mine = com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER.equals(runOn);
        if (ws == null || ws.isLocal()) {
            return !mine;
        }
        Optional<Worker> w = workers.find(ws.worker());
        if (w.isEmpty()) {
            return !mine;
        }
        if (WorkerService.embeddedId().equals(w.get().id())) {
            if (!localAllowed()) {
                return false;
            }
            // On a single-machine install this server's Worker is the cloud's. For "my computer", it stands in only
            // while none of theirs is online, as place() picks: once one is, their work moves there.
            return !mine || user == null || TenantContext.current().isEmpty() || theirs(user, null).isEmpty();
        }
        if (!w.get().personal()) {
            return !mine;
        }
        return mine && user != null && user.equals(w.get().ownerId())
                && TenantContext.current().map(c -> c.equals(w.get().companyId())).orElse(false);
    }

    public boolean usable(String workspace) {
        WorkspaceRef ws = WorkspaceRef.of(workspace);
        if (ws == null || ws.isLocal() || registry.link(ws.worker()).isEmpty()) {
            return false;
        }
        if (WorkerService.embeddedId().equals(ws.worker())) {
            return localAllowed();
        }
        // An employee's own computer: only while its company still allows them (turned off: nothing more goes there).
        return workers.find(ws.worker()).filter(Worker::personal)
                .map(w -> personal != null && TenantContext.call(w.companyId(), personal::allowed))
                .orElse(true);
    }

    /** A Worker that can run persistent sandboxes now, and the strong isolation level it runs them at. */
    public record SandboxMachine(String worker, String isolation) {
    }

    /**
     * Whether this deployment runs strong isolation: the platform's default expected level is docker, gvisor or
     * microvm. Only then do employees and projects get persistent sandboxes; weaker levels keep per-run workspaces.
     */
    public boolean strongIsolation() {
        if (isolation == null) {
            return false;
        }
        String level = isolation.platformDefault();
        return com.superagent.core.worker.IsolationLevel.rank(level)
                >= com.superagent.core.worker.IsolationLevel.rank(com.superagent.core.worker.IsolationLevel.DOCKER);
    }

    /**
     * The Worker a new persistent sandbox goes on: online, taking work, reporting {@code sandbox-persistent}, and
     * expected to run a strong level it can run (meeting the company's minimum). Empty: none is able now, or no strong
     * level is expected (then there are no persistent sandboxes).
     */
    public Optional<SandboxMachine> sandboxMachine() {
        if (isolation == null) {
            return Optional.empty();
        }
        String min = isolation.companyMin();
        List<Worker> able = registry.online().stream()
                .map(workers::find).flatMap(Optional::stream)
                .filter(WorkspacePlacement::takesWork)
                .filter(w -> !w.personal())
                .filter(w -> !WorkerService.embeddedId().equals(w.id()) || localAllowed())
                .filter(w -> has(reported(w).path(CAPABILITIES),
                        com.superagent.worker.protocol.Capabilities.SANDBOX_PERSISTENT))
                .filter(w -> {
                    String level = isolation.expected(w.desiredIsolation());
                    return level != null
                            && com.superagent.core.worker.IsolationLevel.rank(level)
                            >= com.superagent.core.worker.IsolationLevel.rank(com.superagent.core.worker.IsolationLevel.DOCKER)
                            && IsolationSettings.supported(w).contains(level)
                            && com.superagent.core.worker.IsolationLevel.atLeast(level, min);
                })
                .sorted(mostRoomFirst())
                .toList();
        if (able.isEmpty()) {
            return Optional.empty();
        }
        Worker w = able.get(0);
        String level = isolation.expected(w.desiredIsolation());
        return Optional.of(new SandboxMachine(w.id(), level));
    }

    /** {@code cli}: a CLI, or another program it reports (npx for a connector's server); null: any. */
    private Optional<Worker> pick(String cli) {
        return choose(candidates(cli), null);
    }

    private List<Worker> candidates(String cli) {
        return candidates(cli, true);
    }

    /** @param applyIsolation: false leaves out nothing for the expected isolation level (to say why none is left). */
    private List<Worker> candidates(String cli, boolean applyIsolation) {
        return registry.online().stream()
                .map(workers::find).flatMap(Optional::stream)
                .filter(WorkspacePlacement::takesWork)
                .filter(w -> !w.personal()) // an employee's own computer takes only what's sent to it (v0.4 §5)
                .filter(w -> !WorkerService.embeddedId().equals(w.id()) || localAllowed())
                .filter(w -> !reported(w).path("workspaces").asText().isBlank())
                .filter(w -> cli == null || !reported(w).has("clis") || has(reported(w).path("clis"), cli)
                        || has(reported(w).path("programs"), cli))
                .filter(w -> !applyIsolation || meetsIsolation(w))
                .toList();
    }

    /**
     * Whether {@code w} meets the isolation policy: it can run the level expected of it (its own desired level, else
     * the platform default), and the level a run there would actually use is at least the company's minimum.
     */
    private boolean meetsIsolation(Worker w) {
        if (isolation == null) {
            return true;
        }
        String expected = isolation.expected(w.desiredIsolation());
        if (expected != null && !IsolationSettings.supported(w).contains(expected)) {
            return false;
        }
        String min = isolation.companyMin();
        if (min == null) {
            return true;
        }
        String level = expected != null ? expected : w.isolation();
        return com.superagent.core.worker.IsolationLevel.atLeast(level, min);
    }

    /**
     * The isolation level a run on {@code workerId} is expected to use now: its own desired level, else the platform
     * default, else the level it reported. Null when the Worker isn't known.
     */
    public String isolationFor(String workerId) {
        Worker w = workers.find(workerId).orElse(null);
        if (w == null) {
            return null;
        }
        String expected = isolation == null ? null : isolation.expected(w.desiredIsolation());
        return expected != null ? expected : w.isolation();
    }

    /**
     * Why no Worker can meet the expected isolation level, when that is what leaves the list empty: what was expected
     * and what the online machines say they can run. Null when {@code beforeFilter} is empty or someone qualifies.
     */
    private String isolationRefused(List<Worker> beforeFilter) {
        if (isolation == null || beforeFilter.isEmpty() || beforeFilter.stream().anyMatch(this::meetsIsolation)) {
            return null;
        }
        // The company's minimum is what leaves them out, when every machine could run its expected level otherwise.
        String min = isolation.companyMin();
        boolean expectedMet = beforeFilter.stream().anyMatch(w -> {
            String e = isolation.expected(w.desiredIsolation());
            return e == null || IsolationSettings.supported(w).contains(e);
        });
        if (min != null && expectedMet) {
            java.util.Set<String> levels = new java.util.LinkedHashSet<>();
            for (Worker w : beforeFilter) {
                String e = isolation.expected(w.desiredIsolation());
                levels.add(e != null ? e : w.isolation());
            }
            return "没有满足公司最低隔离级别（" + min + "）的执行机器：在线的机器只运行 "
                    + String.join(" / ", levels)
                    + "。不会降级运行；在公司的最低隔离级别调低，或接入满足要求的机器后继续";
        }
        java.util.Set<String> expected = new java.util.LinkedHashSet<>();
        java.util.Set<String> have = new java.util.LinkedHashSet<>();
        for (Worker w : beforeFilter) {
            String e = isolation.expected(w.desiredIsolation());
            if (e != null) {
                expected.add(e);
            }
            have.addAll(IsolationSettings.supported(w));
        }
        return "没有满足隔离期望级别（" + String.join(" / ", expected) + "）的执行机器：在线的机器只能运行 "
                + (have.isEmpty() ? "无" : String.join(" / ", have))
                + "。不会降级运行；调整「执行机器」页的期望级别，或接入支持该级别的机器后继续";
    }

    /**
     * Of {@code all}, those not busy with another company (all, when every one is): {@code user}'s preferred one when
     * it's among them with room left; otherwise the one with the most room, recorded as their preferred one now.
     */
    private Optional<Worker> choose(List<Worker> all, String user) {
        return choose(all, user, com.superagent.core.worker.WorkerPreferenceStore.CLOUD);
    }

    /** {@code runOn}: which of the employee's preferred Workers counts (one per place their runs go). */
    private Optional<Worker> choose(List<Worker> all, String user, String runOn) {
        List<Worker> free = all.stream().filter(this::freeOfOthers).toList();
        List<Worker> able = free.isEmpty() ? all : free; // all busy with others: the start waits for one
        boolean prefers = user != null && preferences != null;
        if (prefers) {
            Optional<String> preferred = preferences.find(user, runOn);
            Optional<Worker> there = able.stream().filter(w -> preferred.filter(w.id()::equals).isPresent())
                    .filter(w -> room(w) > 0).findFirst();
            if (there.isPresent()) {
                preferences.save(user, runOn, there.get().id(), java.time.Instant.now());
                return there;
            }
        }
        Optional<Worker> best = able.stream().min(mostRoomFirst());
        if (prefers) {
            best.ifPresent(w -> preferences.save(user, runOn, w.id(), java.time.Instant.now()));
        }
        return best;
    }

    /** Whether the current company's run could go on {@code w} now as far as other companies' runs go. */
    private boolean freeOfOthers(Worker w) {
        String company = TenantContext.require();
        Optional<com.superagent.worker.remote.WorkerLink> link = registry.link(w.id());
        if (link.isEmpty()) {
            return true;
        }
        return workerRoom != null ? workerRoom.freeOfOthers(link.get(), w, company)
                : WorkerRoom.mixes(w) || !link.get().runsOtherThan(company);
    }

    /** Places left on it: its capacity less what it runs. */
    private int room(Worker w) {
        return Math.max(1, w.capacity()) - running(w);
    }

    /** What it runs: as its last heartbeat said, or what was started there since, whichever is more. */
    private int running(Worker w) {
        return Math.max(registry.running(w.id()),
                registry.link(w.id()).map(com.superagent.worker.remote.WorkerLink::running).orElse(0));
    }

    /**
     * The one with the most room left first; of equals, the one running least. One with no room left is still taken
     * when none has any: the start then waits for room there ({@link WorkerRoom}).
     */
    private Comparator<Worker> mostRoomFirst() {
        return Comparator.<Worker>comparingInt(w -> -room(w)).thenComparingInt(this::running);
    }

    /** Connected (the caller checked) and neither draining nor revoked. */
    private static boolean takesWork(Worker w) {
        return w.state() != Worker.State.DRAINING && w.state() != Worker.State.REVOKED;
    }

    /**
     * Whether a Worker reported {@code cli}: a runner's name (qoder, deepseek, glm) or a program's. A Worker reports
     * programs, as the catalog names them (qoderclicn, dsh, claude), so a runner's name is looked up there first.
     */
    static boolean has(JsonNode clis, String cli) {
        String program = com.superagent.core.provider.ProviderCatalog.find(cli)
                .map(com.superagent.core.provider.ProviderCatalog.Entry::cli).orElse(cli);
        for (JsonNode c : clis) {
            if (cli.equals(c.asText()) || program.equals(c.asText())) {
                return true;
            }
        }
        return false;
    }

    /** The models its CLIs' accounts may use, as it reported them: every listing CLI's, in order, each once. */
    public static List<String> modelsOn(Worker w) {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        reported(w).path("models").forEach(list -> list.forEach(m -> all.add(m.asText())));
        return List.copyOf(all);
    }

    /** What {@code user}'s own computers online now say a {@code cli} (catalog key) run there may use. */
    public List<String> modelsOnTheirComputer(String user, String cli) {
        String program = com.superagent.core.provider.ProviderCatalog.find(cli).map(com.superagent.core.provider.ProviderCatalog.Entry::cli)
                .orElse(cli);
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        theirs(user, null).forEach(w -> reported(w).path("models").path(program).forEach(m -> all.add(m.asText())));
        return List.copyOf(all);
    }

    /** The review model {@code user} set on one of their computers online now, if any. */
    public Optional<String> reviewModelOnTheirComputer(String user) {
        return theirs(user, null).stream().map(w -> WorkerService.options(workers, w.id()).reviewModel())
                .filter(m -> m != null && !m.isBlank()).findFirst();
    }

    /**
     * Where {@code w} keeps workspaces, as the workspace texts here write it: with forward slashes, so a Windows
     * computer's {@code C:\Users\…} becomes {@code C:/Users/…}, which Windows takes as well and which joins with "/".
     */
    static String workspacesOf(Worker w) {
        return reported(w).path("workspaces").asText().replace('\\', '/');
    }

    private static JsonNode reported(Worker w) {
        try {
            return w.info() == null ? JSON.createObjectNode() : JSON.readTree(w.info());
        } catch (IOException e) {
            return JSON.createObjectNode();
        }
    }
}
