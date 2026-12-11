package com.superagent.worker;

import com.superagent.core.process.LaunchSpec;
import com.superagent.core.process.LaunchedProcess;
import com.superagent.runtime.sandbox.RunSandbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Best-effort metadata only: never records tool input, output, arguments, environment or credentials. */
final class ProcessPermissionDiagnostics {
    private static final Logger log = LoggerFactory.getLogger(ProcessPermissionDiagnostics.class);
    private static final Set<String> CLIS = Set.of("claude", "codex", "kimi", "dsh", "qwen", "grok", "gemini",
            "qoder", "opencode", "codebuddy", "minimax", "glm");
    private static final List<String> SIGNALS = List.of("operation not permitted", "permission denied", "permissionerror", "eacces", "eperm");
    private static final java.util.concurrent.ScheduledExecutorService SAMPLER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "worker-permission-diagnostics");
        thread.setDaemon(true);
        return thread;
    });
    private static final int MAX_CHILDREN = 64;
    private final String run;
    private final LaunchedProcess process;
    private final LaunchSpec spec;
    private final String isolation;
    private final Map<Long, Child> children = new LinkedHashMap<>();
    private final AtomicBoolean reported = new AtomicBoolean();
    private final StringBuilder recent = new StringBuilder();
    private volatile ScheduledFuture<?> sampler;

    private record Child(long pid, long parent, String executable, Instant firstSeen, Instant lastSeen) { }

    static ProcessPermissionDiagnostics start(String run, LaunchedProcess process, LaunchSpec spec) {
        if (spec == null || spec.argv().isEmpty() || process.pid() <= 0) return null;
        String executable;
        try { executable = Path.of(spec.argv().get(0)).getFileName().toString().toLowerCase(Locale.ROOT); }
        catch (RuntimeException e) { return null; }
        if (!CLIS.contains(executable)) return null;
        ProcessPermissionDiagnostics diagnostics = new ProcessPermissionDiagnostics(run, process, spec);
        diagnostics.sampler = SAMPLER.scheduleWithFixedDelay(diagnostics::sampleSafely, 0, 150, TimeUnit.MILLISECONDS);
        return diagnostics;
    }

    private ProcessPermissionDiagnostics(String run, LaunchedProcess process, LaunchSpec spec) {
        this.run = run;
        this.process = process;
        this.spec = spec;
        this.isolation = RunSandbox.current().isolation();
    }

    private void sampleSafely() {
        try { sample(); } catch (RuntimeException ignored) { /* diagnostics must never stop a run */ }
    }

    private void sample() {
        ProcessHandle.of(process.pid()).ifPresent(parent -> parent.descendants().forEach(child -> {
            Instant now = Instant.now();
            String executable = child.info().command().map(command -> {
                try { return Path.of(command).getFileName().toString(); }
                catch (RuntimeException e) { return "unknown"; }
            }).orElse("unknown");
            long ppid = child.parent().map(ProcessHandle::pid).orElse(-1L);
            synchronized (children) {
                Child before = children.get(child.pid());
                children.put(child.pid(), new Child(child.pid(), ppid, executable,
                        before == null ? now : before.firstSeen(), now));
                while (children.size() > MAX_CHILDREN) children.remove(children.keySet().iterator().next());
            }
        }));
    }

    /** A candidate signal, not proof of which process or path was rejected. */
    synchronized void observe(byte[] bytes) {
        if (reported.get()) return;
        recent.append(new String(bytes, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT));
        boolean found = SIGNALS.stream().anyMatch(signal -> recent.indexOf(signal) >= 0);
        if (recent.length() > 256) recent.delete(0, recent.length() - 256);
        if (found && reported.compareAndSet(false, true)) {
            Thread.ofVirtual().name("worker-permission-report").start(this::reportSafely);
        }
    }

    private void reportSafely() {
        try { report(); } catch (RuntimeException e) { log.warn("permission diagnostic unavailable: run={} error={}", run, e.getClass().getSimpleName()); }
    }

    private void report() {
        sampleSafely();
        List<Child> snapshot;
        synchronized (children) { snapshot = new ArrayList<>(children.values()); }
        List<String> flags = new ArrayList<>();
        for (String flag : List.of("--add-dir", "--permission-mode", "--dangerously-skip-permissions", "--dangerously-bypass-approvals-and-sandbox", "--tools", "--allowedTools", "-s")) {
            if (spec.argv().contains(flag)) flags.add(flag);
        }
        log.warn("permission diagnostic: run={} cli_pid={} workdir={} configured_writable={} worker_isolation={} confined={} cli_flags={} cli_permission_mode={} codex_sandbox={} os={} observed_children={} (sampled every 150ms; short-lived children may be missing; signal is not proof of denial)",
                run, process.pid(), spec.workdir(), spec.writable(), isolation, spec.confined(), flags,
                safeOption("--permission-mode", Set.of("acceptEdits", "auto", "bypassPermissions", "manual", "dontAsk", "plan")),
                safeOption("-s", Set.of("read-only", "workspace-write", "danger-full-access")),
                System.getProperty("os.name"), snapshot);
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac") && spec.workdir() != null) {
            List<Long> live = new ArrayList<>();
            if (ProcessHandle.of(process.pid()).map(ProcessHandle::isAlive).orElse(false)) live.add(process.pid());
            for (int i = snapshot.size() - 1; i >= 0 && live.size() < 7; i--) {
                long pid = snapshot.get(i).pid();
                if (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) live.add(pid);
            }
            log.warn("permission diagnostic: run={} macos_sandbox_check={} (best effort; file-write-create at workspace, live processes only; not a check of CLI tool policy or the failed file)",
                    run, macSandboxCheck(spec.workdir(), live));
        }
    }

    private String safeOption(String flag, Set<String> allowed) {
        int index = spec.argv().indexOf(flag);
        if (index < 0 || index + 1 >= spec.argv().size()) return "not specified";
        String value = spec.argv().get(index + 1);
        return allowed.contains(value) ? value : "other";
    }

    private static String macSandboxCheck(Path workdir, List<Long> pids) {
        if (pids.isEmpty()) return "unavailable: no live sampled processes";
        // sandbox_check is a best-effort OS query, not an authorization or an attempt to change the sandbox.
        String script = "import ctypes,sys\n"
                + "s=ctypes.CDLL('/usr/lib/system/libsystem_sandbox.dylib',use_errno=True)\n"
                + "f=s.sandbox_check; f.restype=ctypes.c_int\n"
                + "for p in sys.argv[2:]:\n"
                + " ctypes.set_errno(0); r=f(int(p),b'file-write-create',0x10,sys.argv[1].encode()); print(p, r, ctypes.get_errno())\n";
        List<String> cmd = new ArrayList<>(List.of("/usr/bin/python3", "-c", script, workdir.toString()));
        pids.forEach(pid -> cmd.add(Long.toString(pid)));
        Process query = null;
        try {
            query = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            if (!query.waitFor(2, TimeUnit.SECONDS)) return "unavailable: query timed out";
            if (query.exitValue() != 0) return "unavailable: query failed";
            String output = new String(query.getInputStream().readNBytes(2048), StandardCharsets.UTF_8);
            List<String> checks = new ArrayList<>();
            for (String line : output.split("\\R")) {
                String[] parts = line.strip().split("\\s+");
                if (parts.length != 3) continue;
                long pid = Long.parseLong(parts[0]);
                if (!pids.contains(pid) || !ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) continue;
                checks.add(pid + ":" + switch (parts[1]) { case "0" -> "allowed"; case "1" -> "denied"; default -> "unknown(errno=" + parts[2] + ")"; });
            }
            return checks.isEmpty() ? "unavailable: processes exited" : checks.toString();
        } catch (IOException | RuntimeException e) {
            return "unavailable: " + e.getClass().getSimpleName();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "unavailable: interrupted";
        } finally {
            if (query != null && query.isAlive()) query.destroyForcibly();
        }
    }

    void close() {
        ScheduledFuture<?> scheduled = sampler;
        if (scheduled != null) scheduled.cancel(false);
    }
}
