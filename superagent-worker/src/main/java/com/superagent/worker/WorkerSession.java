package com.superagent.worker;

import com.superagent.core.process.LaunchSpec;
import com.superagent.core.process.ProcessLauncher;
import com.superagent.core.process.StagedFile;
import com.superagent.core.workspace.WorkspaceFiles;
import com.superagent.core.workspace.WorkspaceRef;
import com.superagent.worker.protocol.Channel;
import com.superagent.worker.protocol.Message;
import com.superagent.worker.protocol.Wire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Worker's side of one connection to a control plane: each request carried out with this machine's ProcessLauncher
 * and WorkspaceFiles, the same ones the server uses for its own machine, so the safety they hold (the environment
 * allowlist, the sandbox, the process-tree kill, paths kept inside a workspace) holds here unchanged.
 */
public final class WorkerSession implements Channel.Receiver {

    private static final Logger log = LoggerFactory.getLogger(WorkerSession.class);

    private final ProcessLauncher launcher;
    private final WorkspaceFiles files;
    private final Map<String, RunningProcess> running = new ConcurrentHashMap<>();
    /** Where each running run works: kept from the sweeper, and ended with its employee's {@code user.drop}. */
    private final Map<String, java.nio.file.Path> workdirs = new ConcurrentHashMap<>();
    private volatile java.nio.file.Path workspaces; // this Worker's workspaces; null: user.drop removes none
    private volatile WorkspaceCap workspaceCap; // null: no disk cap on a run's workspace

    public void workspaces(java.nio.file.Path root) {
        this.workspaces = root.toAbsolutePath().normalize();
    }

    /** Refuses a new run when its owner's workspaces are over the disk soft cap. */
    public void workspaceCap(WorkspaceCap cap) {
        this.workspaceCap = cap;
    }

    /** Whether a run works in {@code dir} or under it now. */
    boolean inUse(java.nio.file.Path dir) {
        java.nio.file.Path d = dir.toAbsolutePath().normalize();
        return workdirs.values().stream().anyMatch(w -> w.startsWith(d));
    }
    /** Runs that ended, with when: kept for a grace so a control plane that comes back gets their exits. */
    private final Map<String, java.time.Instant> ended = new ConcurrentHashMap<>();
    private final java.util.concurrent.ScheduledExecutorService timer = java.util.concurrent.Executors
            .newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "worker-session");
                t.setDaemon(true);
                return t;
            });
    private volatile Duration grace = Duration.ofMinutes(5);
    private volatile java.util.concurrent.ScheduledFuture<?> expiry;
    /** Every run id ever started here: a second start of one is refused, never run (the idempotency rule). */
    private final Set<String> seen = ConcurrentHashMap.newKeySet();
    private volatile Channel channel;

    private volatile WorkerHttp http;
    private volatile FilesMcp filesMcp;
    /** Persistent sandbox drivers at this Worker's strong isolation levels; null: none. */
    private volatile java.util.function.Supplier<List<com.superagent.core.sandbox.SandboxDriver>> sandboxes;
    /** Where {@code ${files-mcp}} goes when there's no file MCP for a run (no workspace, or none on this Worker). */
    static final String NO_FILES_MCP = "http://127.0.0.1:9/no-files-mcp";

    public WorkerSession(ProcessLauncher launcher, WorkspaceFiles files) {
        this.launcher = launcher;
        this.files = files;
    }

    /** On an employee's own computer: where runs and workspace calls may be (null: anywhere, a platform's Worker). */
    private volatile List<java.nio.file.Path> confinedTo;
    private volatile java.util.function.Supplier<Boolean> idle = () -> null;

    void confineTo(List<java.nio.file.Path> roots) {
        this.confinedTo = roots == null ? null : List.copyOf(roots);
    }

    void idleWith(java.util.function.Supplier<Boolean> idle) {
        this.idle = idle;
    }

    /** Whether the computer is idle now (null: it can't tell, or isn't anyone's own). */
    Boolean idle() {
        return idle.get();
    }

    /** Refused outside where its owner lets runs be (v0.4 §7). */
    private void checkWithin(java.nio.file.Path path, String what) {
        List<java.nio.file.Path> roots = confinedTo;
        if (roots != null && path != null && !path.toString().startsWith("${") && !PersonalMachine.within(path, roots)) {
            throw new IllegalArgumentException(what + " " + path + " is outside the directories this computer allows");
        }
    }

    private void checkWithin(LaunchSpec spec) {
        checkWithin(spec.workdir(), "workdir");
        spec.writable().forEach(w -> checkWithin(java.nio.file.Path.of(w), "writable"));
    }

    /**
     * What the Worker itself requires of a run, whatever the control plane asked (M7): only the platform's own
     * processes may run unconfined or inherit the Worker's environment. An agent run, a build check or a Connector
     * STDIO server is always confined in a directory and gets an allowlisted environment.
     */
    private static void admit(LaunchSpec spec) {
        if (spec.platform()) {
            // The platform's own probe/tool only: a CLI this Worker resolves itself (findCli) and nothing mounted
            // writable. A run marked platform that doesn't have that shape is refused.
            if (!spec.findCli() || !spec.writable().isEmpty()) {
                throw new IllegalArgumentException(
                        "a platform run must be a CLI on this Worker's path with no writable directories");
            }
            return;
        }
        if (spec.inheritEnv()) {
            throw new IllegalArgumentException("a run may not inherit the Worker's environment");
        }
        if (!spec.confined()) {
            throw new IllegalArgumentException("a run must be confined");
        }
        if (spec.workdir() == null) {
            throw new IllegalArgumentException("a confined run needs a working directory");
        }
    }

    /** The persistent sandbox drivers this Worker can run (docker / gvisor / microvm); absent: none. */
    public void sandboxes(java.util.function.Supplier<List<com.superagent.core.sandbox.SandboxDriver>> drivers) {
        this.sandboxes = drivers;
    }

    /** How large files go to and from the control plane (absent: a call that needs it fails). */
    public void http(WorkerHttp http) {
        this.http = http;
    }

    /** This Worker's file MCP, which runs reach at {@code ${files-mcp}} (absent: they get an address that answers nothing). */
    void filesMcp(FilesMcp filesMcp) {
        this.filesMcp = filesMcp;
    }

    private volatile String gatewayAt = NO_GATEWAY;
    private volatile com.superagent.worker.gateway.AskedKeys keys;
    /** Where {@code ${model-gateway}} goes when this Worker has none. */
    static final String NO_GATEWAY = "http://127.0.0.1:9/no-model-gateway";

    /** This Worker's model gateway, which runs reach at {@code ${model-gateway}}, and how it asks for keys. */
    void gateway(String address, com.superagent.worker.gateway.AskedKeys keys) {
        this.gatewayAt = address;
        this.keys = keys;
    }

    /** How many of its processes run now (for the heartbeat). */
    public int running() {
        return (int) running.keySet().stream().filter(r -> !ended.containsKey(r)).count();
    }

    /** The channel answers go out on, a new one after each reconnect; set before the first message comes in. */
    public void attach(Channel channel) {
        this.channel = channel;
        java.util.concurrent.ScheduledFuture<?> e = expiry;
        if (e != null) {
            e.cancel(false);
        }
    }

    /** How long runs wait for the control plane after a drop (it says so when it registers us). */
    public void grace(Duration grace) {
        this.grace = grace;
    }

    /**
     * Back after a drop (or first registered): the runs it still has, then what they sent that wasn't acknowledged and
     * the exits of those that ended meanwhile, in their order.
     */
    public void resume() {
        send(new Message.Resume(List.copyOf(running.keySet()), running.values().stream().map(RunningProcess::held).toList()));
        running.values().forEach(p -> p.resend(this::send));
    }

    private volatile java.nio.file.Path spools; // null: output isn't spooled, so no run can be taken back

    /** Where each run's output is spooled for a control plane that restarts while it runs; what an earlier start left goes. */
    public void spools(java.nio.file.Path dir) {
        try {
            java.nio.file.Files.createDirectories(dir);
            try (java.util.stream.Stream<java.nio.file.Path> old = java.nio.file.Files.list(dir)) {
                for (java.nio.file.Path f : old.toList()) {
                    java.nio.file.Files.deleteIfExists(f);
                }
            }
            this.spools = dir;
        } catch (IOException e) {
            log.warn("no output spool in {} ({}): runs here can't be taken back after a control plane restart", dir, e.getMessage());
        }
    }

    private java.nio.file.Path spoolOf(String run) {
        java.nio.file.Path dir = spools;
        return dir == null || !run.matches("[A-Za-z0-9._-]{1,128}") ? null : dir.resolve(run + ".out");
    }

    /** Sends on the current channel now, or throws: nothing to keep for later (a gateway's ask waits for its answer). */
    public void sendNow(Message m) {
        Channel c = channel;
        if (c == null) {
            throw new IllegalStateException("not connected to the control plane");
        }
        c.send(m);
    }

    /** Sends on the current channel; while there's none (dropped), it's kept for {@link #resume}. */
    private void send(Message m) {
        try {
            channel.send(m);
        } catch (RuntimeException e) {
            log.debug("not sent ({}): kept for when the control plane is back", e.getMessage());
        }
    }

    @Override
    public void receive(Message m) {
        switch (m) {
            case Message.ProcStart s -> start(s);
            case Message.ProcStdin s -> withRun(s.run(), p -> p.stdin(s));
            case Message.ProcAck a -> withRun(a.run(), p -> p.ack(a.seq()));
            case Message.ProcKill k -> withRun(k.run(), RunningProcess::kill);
            case Message.ProcReplay r -> withRun(r.run(), p -> Thread.ofVirtual().start(() -> p.replay(r.fromSeq(), this::send)));
            case Message.ProcTerminate t -> withRun(t.run(), p -> p.terminate(t.graceMillis()));
            case Message.WsCall c -> Thread.ofVirtual().start(() -> send(call(c)));
            case Message.UserDrop d -> Thread.ofVirtual().start(() -> drop(d));
            case Message.SandboxCall c -> Thread.ofVirtual().start(() -> {
                Message.SandboxResult r = sandboxCall(c);
                if (r != null) {
                    send(r);
                }
            });
            case Message.GatewayKey k -> {
                com.superagent.worker.gateway.AskedKeys asked = keys;
                if (asked != null) {
                    asked.answered(k);
                }
            }
            default -> log.debug("ignored {}", m.getClass().getSimpleName()); // not one a Worker is sent
        }
    }

    /**
     * The connection dropped: runs go on and keep their output; if the control plane isn't back within the grace,
     * they end (nobody would read them), and what ended is forgotten.
     */
    @Override
    public void closed() {
        expiry = timer.schedule(this::expire, grace.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    /** Ends every run now: the control plane is gone for good (or the Worker is stopping). */
    public void expire() {
        running.values().forEach(p -> {
            p.kill();
            p.forget();
        });
        running.clear();
        ended.clear();
    }

    /** Forgets runs that ended more than a grace ago. */
    private void forgetEnded() {
        java.time.Instant before = java.time.Instant.now().minus(grace);
        ended.forEach((run, at) -> {
            if (at.isBefore(before)) {
                ended.remove(run);
                RunningProcess gone = running.remove(run);
                if (gone != null) {
                    gone.forget();
                }
            }
        });
    }

    private void start(Message.ProcStart s) {
        if (!seen.add(s.run())) {
            send(new Message.ProcRejected(s.run(), error(Message.ErrorCode.duplicate,
                    "run " + s.run() + " was started before", false)));
            return;
        }
        long received = System.nanoTime();
        LaunchSpec spec;
        try {
            spec = spec(s.spec());
            checkWithin(spec);
            admit(spec);
        } catch (RuntimeException e) {
            send(new Message.ProcRejected(s.run(), errorOf(e)));
            return;
        }
        String filesAt = null;
        if (usesFilesMcp(spec)) {
            FilesMcp mcp = filesMcp;
            filesAt = mcp != null && spec.workdir() != null ? mcp.open(s.run(), spec.workdir(), http) : NO_FILES_MCP;
            spec = withFilesMcp(spec, filesAt);
        }
        String opened = NO_FILES_MCP.equals(filesAt) ? null : filesAt;
        spec = fill(spec, com.superagent.core.process.Placeholders.MODEL_GATEWAY, gatewayAt);
        try {
            long prepared = System.nanoTime();
            WorkspaceCap cap = workspaceCap;
            if (cap != null) {
                cap.check(workspaces, spec.workdir());
            }
            com.superagent.core.process.LaunchedProcess process;
            try (com.superagent.runtime.sandbox.Sandbox.RunScope ignored =
                         com.superagent.runtime.sandbox.Sandbox.withRun(s.run())) {
                process = launcher.launch(spec);
            }
            slowStart(s.run(), spec, received, prepared, System.nanoTime());
            RunningProcess p = new RunningProcess(s.run(), process, msg -> {
                send(msg);
                if (msg instanceof Message.ProcExit) {
                    workdirs.remove(s.run());
                    closeFilesMcp(opened);
                    ended.put(s.run(), java.time.Instant.now());
                    timer.schedule(this::forgetEnded, grace.toMillis() + 1000, java.util.concurrent.TimeUnit.MILLISECONDS);
                }
            }, s.spec().company(), spoolOf(s.run()));
            p.enablePermissionDiagnostics(spec);
            p.fillFilesMcp(opened);
            if (spec.workdir() != null && !spec.workdir().toString().startsWith("${")) {
                workdirs.put(s.run(), spec.workdir().toAbsolutePath().normalize());
            }
            running.put(s.run(), p);
            send(new Message.ProcAccepted(s.run(), process.pid()));
            Long ms = s.spec().timeoutMillis();
            p.start(ms == null ? null : Duration.ofMillis(ms));
        } catch (IOException | RuntimeException e) {
            closeFilesMcp(opened);
            send(new Message.ProcRejected(s.run(), errorOf(e)));
        }
    }

    /**
     * Says where a slow start's time went (checks and the files MCP; then staging its files and starting the program),
     * for the turn timing's "dispatch" figure: the control plane counts from sending the start to this answer.
     */
    private static void slowStart(String run, LaunchSpec spec, long received, long prepared, long started) {
        long total = (started - received) / 1_000_000;
        if (total >= 500) {
            String program = spec.argv().isEmpty() ? "?" : java.nio.file.Path.of(spec.argv().get(0)).getFileName().toString();
            log.info("run {} ({}) took {} ms to start here: {} ms checks and files MCP, {} ms staging {} file(s) and "
                    + "starting it", run, program, total, (prepared - received) / 1_000_000, (started - prepared) / 1_000_000,
                    spec.files().size());
        }
    }

    private static final java.util.regex.Pattern DIR_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /**
     * v0.4 §6 {@code user.drop}: the employee left; their runs here end, then their workspaces
     * ({@code <workspaces>/<company>/<user>}) and CLI session caches go.
     */
    void drop(Message.UserDrop d) {
        if (d.company() == null || d.user() == null || !DIR_NAME.matcher(d.company()).matches()
                || !DIR_NAME.matcher(d.user()).matches() || ScratchSweeper.NOT_EMPLOYEES.contains(d.user())) {
            log.warn("user.drop ignored: not an employee's directory ({}/{})", d.company(), d.user());
            return;
        }
        try {
            java.nio.file.Path root = workspaces;
            if (root != null) {
                java.nio.file.Path theirs = root.resolve(d.company()).resolve(d.user());
                workdirs.forEach((run, dir) -> {
                    if (dir.startsWith(theirs)) {
                        withRun(run, RunningProcess::kill);
                    }
                });
                com.superagent.runtime.cli.CliHomes.deleteTree(theirs);
            }
            com.superagent.runtime.cli.CliHomes.dropEmployee(d.company(), d.user());
            log.info("removed the workspaces and CLI session caches of {} in {}", d.user(), d.company());
        } catch (java.io.IOException | RuntimeException e) {
            log.warn("user.drop of {} in {} not finished: {}", d.user(), d.company(), e.toString()); // its leftovers go idle and are swept
        }
    }

    /** One persistent sandbox operation: its answer, or an error body when it could not be carried out. */
    private Message.SandboxResult sandboxCall(Message.SandboxCall c) {
        try {
            java.util.List<com.superagent.core.sandbox.SandboxDriver> drivers = sandboxes == null ? List.of()
                    : sandboxes.get();
            if (drivers.isEmpty()) {
                throw new IllegalArgumentException("this Worker has no persistent sandbox driver");
            }
            if (c.op() == Message.SandboxOp.adopt) {
                List<Message.SandboxInfo> all = new java.util.ArrayList<>();
                for (var d : drivers) {
                    d.adopt().forEach(i -> all.add(sandboxInfo(i)));
                }
                return new Message.SandboxResult(c.id(), null, null, List.copyOf(all), null, null, null);
            }
            if (c.spec() == null) {
                throw new IllegalArgumentException("spec is required for " + c.op());
            }
            var d = drivers.stream().filter(x -> x.isolation().equals(c.spec().isolation())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("this Worker cannot run sandboxes with isolation "
                            + c.spec().isolation()));
            var spec = new com.superagent.core.sandbox.SandboxDriver.Spec(c.spec().sandbox(), c.spec().key(),
                    c.spec().isolation(), c.spec().cpus(), c.spec().memoryMb(), c.spec().diskGb());
            return switch (c.op()) {
                case ensure -> new Message.SandboxResult(c.id(), null, sandboxInfo(d.ensure(spec)), null, null, null, null);
                case start -> new Message.SandboxResult(c.id(), null, sandboxInfo(d.start(spec)), null, null, null, null);
                case stop -> new Message.SandboxResult(c.id(), null, sandboxInfo(d.stop(spec)), null, null, null, null);
                case remove -> {
                    d.remove(spec);
                    yield new Message.SandboxResult(c.id(), null, null, null, null, null, null);
                }
                case exec -> {
                    var r = d.exec(spec, c.argv() == null ? List.of() : c.argv(), c.workdir(),
                            c.env() == null ? Map.of() : c.env(), c.timeoutMillis());
                    yield new Message.SandboxResult(c.id(), null, null, null, r.exitCode(), r.stdout(), r.stderr());
                }
                case stats -> new Message.SandboxResult(c.id(), null, sandboxInfo(d.stats(spec)), null, null, null, null);
                case adopt -> throw new IllegalStateException("adopt is answered above");
            };
        } catch (IllegalArgumentException e) {
            return new Message.SandboxResult(c.id(), new Message.ErrorBody(Message.ErrorCode.invalid, e.getMessage(),
                    false), null, null, null, null, null);
        } catch (java.io.IOException e) {
            return new Message.SandboxResult(c.id(), new Message.ErrorBody(Message.ErrorCode.io, e.getMessage(), true),
                    null, null, null, null, null);
        } catch (RuntimeException e) {
            return new Message.SandboxResult(c.id(), new Message.ErrorBody(Message.ErrorCode.internal, e.toString(),
                    false), null, null, null, null, null);
        }
    }

    private static Message.SandboxInfo sandboxInfo(com.superagent.core.sandbox.SandboxDriver.Info i) {
        return new Message.SandboxInfo(i.sandbox(), i.container(), i.volume(), i.home(), i.status(), i.cpuPercent(),
                i.memoryUsedMb(), i.diskUsedMb());
    }

    private void closeFilesMcp(String address) {
        FilesMcp mcp = filesMcp;
        if (address != null && mcp != null) {
            mcp.close(address);
        }
    }


    static boolean usesFilesMcp(LaunchSpec s) {
        return uses(s, com.superagent.core.process.Placeholders.FILES_MCP);
    }

    private static boolean uses(LaunchSpec s, String p) {
        byte[] bytes = p.getBytes(StandardCharsets.UTF_8);
        return s.argv().stream().anyMatch(a -> a.contains(p)) || s.env().values().stream().anyMatch(v -> v != null && v.contains(p))
                || s.files().stream().anyMatch(f -> indexOf(f.content(), bytes) >= 0);
    }

    /** {@code s} with {@code ${files-mcp}} made {@code address} in its argv, env values and staged files' content. */
    static LaunchSpec withFilesMcp(LaunchSpec s, String address) {
        return fill(s, com.superagent.core.process.Placeholders.FILES_MCP, address);
    }

    /** {@code s} with placeholder {@code p} made {@code address} in its argv, env values and staged files' content. */
    static LaunchSpec fill(LaunchSpec s, String p, String address) {
        if (!uses(s, p)) {
            return s;
        }
        byte[] bytes = p.getBytes(StandardCharsets.UTF_8);
        Map<String, String> env = new java.util.LinkedHashMap<>();
        s.env().forEach((k, v) -> env.put(k, v == null ? null : v.replace(p, address)));
        List<StagedFile> files = s.files().stream().map(f -> indexOf(f.content(), bytes) < 0 ? f
                : new StagedFile(f.path(), new String(f.content(), StandardCharsets.UTF_8).replace(p, address)
                .getBytes(StandardCharsets.UTF_8))).toList();
        return new LaunchSpec(s.argv().stream().map(a -> a.replace(p, address)).toList(), s.workdir(), env, s.keepEnv(),
                s.unsetEnv(), s.inheritEnv(), s.findCli(), s.confined(), s.writable(), s.stdout(), s.stdoutFile(), s.stderr(),
                s.tracked(), s.timeout(), s.company(), files, s.worker(), s.collect(), s.key(), s.companyKey(),
                s.isolation(), s.sandbox(), s.sandboxHome(), s.sandboxMaxRuns(), s.platform(), s.egressDomain());
    }

    private static int indexOf(byte[] in, byte[] what) {
        outer:
        for (int i = 0; i + what.length <= in.length; i++) {
            for (int j = 0; j < what.length; j++) {
                if (in[i + j] != what[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    static LaunchSpec spec(Message.ProcSpec p) {
        LaunchSpec spec = LaunchSpec.of(p.argv(), p.workdir() == null ? null : Path.of(p.workdir()))
                .env(p.env() == null ? Map.of() : p.env()).keepEnv(p.keepEnv()).unsetEnv(p.unsetEnv()).inheritEnv(p.inheritEnv())
                .findCli(p.findCli()).stdout(output(p.stdout())).stderr(output(p.stderr())).tracked(true);
        if (p.stdoutFile() != null) {
            spec = spec.stdoutFile(p.stdoutFile());
        }
        if (p.company() != null) {
            spec = spec.company(p.company());
        }
        for (Message.Staged f : p.files() == null ? List.<Message.Staged>of() : p.files()) {
            spec = spec.stage(new StagedFile(f.path(), Wire.bytes(f.data())));
        }
        for (Message.Collect c : p.collect() == null ? List.<Message.Collect>of() : p.collect()) {
            spec = spec.collect(new com.superagent.core.process.Collect(c.env(), c.home(), c.glob(), c.match(), c.tail()));
        }
        if (p.isolation() != null && !p.isolation().isBlank()) {
            spec = spec.isolation(p.isolation());
        }
        if (p.sandbox() != null && !p.sandbox().isBlank()) {
            spec = spec.sandbox(p.sandbox());
        }
        if (p.sandboxHome() != null && !p.sandboxHome().isBlank()) {
            spec = spec.sandboxHome(p.sandboxHome());
        }
        if (p.sandboxMaxRuns() != null) {
            spec = spec.sandboxMaxRuns(p.sandboxMaxRuns());
        }
        if (p.platform() != null && p.platform()) {
            spec = spec.platform(true);
        }
        if (p.egressDomain() != null && !p.egressDomain().isBlank()) {
            spec = spec.egressDomain(p.egressDomain());
        }
        return p.confined() ? spec.confined(p.writable()) : spec;
    }

    private static LaunchSpec.Output output(Message.Output o) {
        return o == null ? LaunchSpec.Output.PIPE : LaunchSpec.Output.valueOf(o.name().toUpperCase(java.util.Locale.ROOT));
    }

    @FunctionalInterface
    private interface RunAction {
        void apply(RunningProcess p) throws IOException;
    }

    private void withRun(String run, RunAction action) {
        RunningProcess p = running.get(run);
        if (p == null) {
            return; // already ended: its exit went out, or is on its way
        }
        try {
            action.apply(p);
        } catch (IOException e) {
            log.debug("run {}: {}", run, e.getMessage()); // its input closed as it ended
        }
    }

    private Message.WsResult call(Message.WsCall c) {
        try {
            checkWithin(reached(c), "workspace");
            // The control plane names this Worker; here, it's this machine.
            return WorkspaceCalls.apply(files, c, new WorkspaceRef(WorkspaceRef.LOCAL, c.ws().root()), http);
        } catch (IOException | RuntimeException e) {
            return new Message.WsResult(c.id(), errorOf(e), null, null, null, null);
        }
    }

    /**
     * What a call reaches: a path in a workspace, or, on the whole machine (its root is {@link WorkspaceRef#MACHINE},
     * "*", not a path on Windows), the absolute path itself; the whole machine as such is outside any allowed directory.
     */
    private static java.nio.file.Path reached(Message.WsCall c) {
        boolean blank = c.path() == null || c.path().isBlank();
        if (WorkspaceRef.MACHINE.equals(c.ws().root())) {
            return blank ? java.nio.file.Path.of(java.io.File.listRoots()[0].getPath()) : java.nio.file.Path.of(c.path()).normalize();
        }
        java.nio.file.Path root = java.nio.file.Path.of(c.ws().root());
        return blank ? root : root.resolve(c.path()).normalize();
    }

    static Message.ErrorBody errorOf(Exception e) {
        String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof IllegalArgumentException) {
            return error(Message.ErrorCode.invalid, why, false);
        }
        return e instanceof IOException ? error(Message.ErrorCode.io, why, true) : error(Message.ErrorCode.internal, why, false);
    }

    static Message.ErrorBody error(Message.ErrorCode code, String message, boolean retryable) {
        return new Message.ErrorBody(code, message, retryable);
    }

    /** One WorkspaceFiles call, as the message names it. */
    static final class WorkspaceCalls {
        private WorkspaceCalls() {
        }

        static Message.WsResult apply(WorkspaceFiles files, Message.WsCall c, WorkspaceRef ws, WorkerHttp http)
                throws IOException {
            String id = c.id(), path = c.path() == null ? "" : c.path();
            if (c.url() != null) {
                return overHttp(files, c, ws, http, path);
            }
            return switch (c.op()) {
                case ensure -> { files.ensure(ws); yield done(id); }
                case stat -> new Message.WsResult(id, null, files.stat(ws, path)
                        .map(e -> new Message.Entry(e.directory(), e.size())).orElse(null), null, null, null);
                case list -> new Message.WsResult(id, null, null, files.list(ws, path), null, null);
                case read -> new Message.WsResult(id, null, null, null, Wire.bytes(files.read(ws, path)), null);
                case write -> { files.write(ws, path, new ByteArrayInputStream(Wire.bytes(c.data()))); yield done(id); }
                case place -> new Message.WsResult(id, null, null, null, null,
                        files.place(ws, path, c.name(), new ByteArrayInputStream(Wire.bytes(c.data()))));
                case mkdirs -> { files.mkdirs(ws, path); yield done(id); }
                case delete -> { files.delete(ws, path); yield done(id); }
                case realPath -> new Message.WsResult(id, null, null, null, null, files.realPath(ws, path).orElse(null));
            };
        }

        /** A large file's content over HTTP instead of in the message. */
        private static Message.WsResult overHttp(WorkspaceFiles files, Message.WsCall c, WorkspaceRef ws, WorkerHttp http,
                                                 String path) throws IOException {
            if (http == null) {
                throw new IOException("this Worker can't transfer large files");
            }
            return switch (c.op()) {
                case write -> {
                    try (java.io.InputStream in = http.get(c.url())) {
                        files.write(ws, path, in);
                    }
                    yield done(c.id());
                }
                case place -> {
                    try (java.io.InputStream in = http.get(c.url())) {
                        yield new Message.WsResult(c.id(), null, null, null, null, files.place(ws, path, c.name(), in));
                    }
                }
                case read -> {
                    try (java.io.InputStream in = files.open(ws, path)) {
                        http.put(c.url(), in);
                    }
                    yield done(c.id());
                }
                default -> throw new IllegalArgumentException(c.op() + " takes no content over HTTP");
            };
        }

        private static Message.WsResult done(String id) {
            return new Message.WsResult(id, null, null, null, null, null);
        }
    }
}
