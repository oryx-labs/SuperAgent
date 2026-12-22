package com.superagent.runtime.sandbox;

import com.superagent.core.sandbox.SandboxDriver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Persistent sandboxes backed by Docker (docs/superagent-runtime-isolation.html §16): a long-lived container per
 * employee or project, created with its work and home volumes under {@code <data-dir>/sandboxes/<key>}, mounted at the
 * same paths inside. It shares the run sandbox's safety: no network, no capabilities, no new privileges, the Worker's
 * user, resource limits, and the relay to the Worker's own services. Commands run in it with {@code docker exec}.
 */
final class DockerPersistentSandboxes implements SandboxDriver {

    private static final Logger log = LoggerFactory.getLogger(DockerPersistentSandboxes.class);

    static final String PERSISTENT_LABEL = "org.superagent.sandbox.persistent";
    static final String SANDBOX_LABEL = "org.superagent.sandbox";
    static final String KEY_LABEL = "org.superagent.sandbox.key";
    static final String PREFIX = "superagent-box-";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final int MAX_OUTPUT = 4 * 1024 * 1024;

    private final String docker;
    private final Path dataDir;
    private final Path dir; // the Worker's sandbox directory: bridge socket, relay classes
    private final Path sandboxes; // <data-dir>/sandboxes
    private final String owner; // the data directory as a string: the Worker's label
    private final String user;
    private final Map<String, String> client;
    private final String isolation;
    private final String runtime; // null: Docker's default (runC)
    private final DockerSandbox.Limits limits;
    private volatile Sandbox.Egress egress;
    /** Runs executing in each sandbox container now (its concurrent-run limit counts these). */
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger> running =
            new java.util.concurrent.ConcurrentHashMap<>();

    DockerPersistentSandboxes(String docker, Path dataDir, String user, Map<String, String> client, String isolation,
                              String runtime) {
        this.docker = docker;
        this.dataDir = dataDir.toAbsolutePath().normalize();
        this.dir = dataDir.toAbsolutePath().normalize().resolve("sandbox");
        this.sandboxes = dataDir.toAbsolutePath().normalize().resolve("sandboxes");
        this.owner = dataDir.toAbsolutePath().normalize().toString();
        this.user = user;
        this.client = client;
        this.isolation = isolation;
        this.runtime = runtime;
        this.limits = DockerSandbox.Limits.of(System.getenv());
    }

    /** The Worker's services are up and reachable at the relay's ports (the same as its run sandbox). */
    void egress(Sandbox.Egress egress) {
        this.egress = egress;
    }

    @Override
    public String isolation() {
        return isolation;
    }

    @Override
    public Info ensure(Spec spec) throws IOException {
        validate(spec);
        Path work = work(spec), home = home(spec);
        Files.createDirectories(work);
        Files.createDirectories(home);
        String name = name(spec);
        String status = status(name);
        if (status == null) {
            create(spec, name, work, home);
            status = "created";
        }
        return info(spec, name, status);
    }

    @Override
    public Info start(Spec spec) throws IOException {
        validate(spec);
        Path work = work(spec), home = home(spec);
        Files.createDirectories(work);
        Files.createDirectories(home);
        String name = name(spec);
        String status = status(name);
        if (!"running".equals(status)) {
            checkDisk(spec, work, home);
        }
        if (status == null) {
            create(spec, name, work, home);
        } else if (!"running".equals(status)) {
            List<String> cmd = List.of(docker, "start", name);
            Run r = run(cmd, client, 60_000);
            if (r.exitCode() != 0) {
                throw new IOException("could not start sandbox " + spec.sandbox() + ": " + r.stderr().strip());
            }
        }
        return info(spec, name, "running");
    }

    @Override
    public Info stop(Spec spec) throws IOException {
        validate(spec);
        String name = name(spec);
        String status = status(name);
        if (status != null && !"exited".equals(status) && !"created".equals(status)) {
            List<String> cmd = List.of(docker, "stop", "-t", "10", name);
            Run r = run(cmd, client, 60_000);
            if (r.exitCode() != 0) {
                throw new IOException("could not stop sandbox " + spec.sandbox() + ": " + r.stderr().strip());
            }
        }
        return info(spec, name, "exited");
    }

    @Override
    public void remove(Spec spec) throws IOException {
        validate(spec);
        String name = name(spec);
        Run r = run(List.of(docker, "rm", "-f", name), client, 60_000);
        if (r.exitCode() != 0 && !r.stderr().contains("No such container")) {
            throw new IOException("could not remove sandbox " + spec.sandbox() + ": " + r.stderr().strip());
        }
        DockerSandbox.deleteTree(sandboxes.resolve(spec.key()));
    }

    @Override
    public Exec exec(Spec spec, List<String> argv, String workdir, Map<String, String> env, Long timeoutMillis)
            throws IOException {
        validate(spec);
        if (argv == null || argv.isEmpty()) {
            throw new IllegalArgumentException("no command to run");
        }
        String name = name(spec);
        if (!"running".equals(status(name))) {
            throw new IOException("sandbox " + spec.sandbox() + " is not running");
        }
        Path work = work(spec), home = home(spec);
        checkDisk(spec, work, home);
        List<String> cmd = new ArrayList<>(List.of(docker, "exec", "--user", user));
        if (workdir != null && !workdir.isBlank()) {
            Path w = Path.of(workdir).toAbsolutePath().normalize();
            if (!w.startsWith(work) && !w.startsWith(home)) {
                throw new IllegalArgumentException("workdir " + workdir + " is outside the sandbox's volumes");
            }
            cmd.addAll(List.of("-w", w.toString()));
        }
        Map<String, String> pass = new LinkedHashMap<>();
        List<String> explicit = new ArrayList<>();
        if (env != null) {
            env.forEach((k, v) -> {
                if (k == null || !ENV_NAME.matcher(k).matches() || k.startsWith("DOCKER_")) {
                    throw new IllegalArgumentException("not an environment variable name: " + k);
                }
                if (v == null) {
                    return;
                }
                if ("PATH".equals(k)) {
                    // Paths only, passed to the container directly: in the docker CLI's own environment it would steer the CLI.
                    explicit.addAll(List.of("-e", "PATH=" + v));
                } else if (unsafeEnvName(k)) {
                    throw new IllegalArgumentException("not allowed in a run's environment: " + k);
                } else {
                    pass.put(k, v);
                }
            });
        }
        pass.keySet().stream().sorted().forEach(k -> cmd.addAll(List.of("-e", k)));
        cmd.addAll(explicit);
        cmd.add(name);
        cmd.addAll(argv);
        Run r = run(cmd, pass, timeoutMillis == null ? 0 : Math.max(1, timeoutMillis));
        return new SandboxDriver.Exec(r.exitCode(), r.stdout(), r.stderr());
    }

    @Override
    public List<Info> adopt() throws IOException {
        String out = DockerSandbox.output(List.of(docker, "ps", "-aq", "--filter", DockerSandbox.OWNER + "=" + owner,
                "--filter", PERSISTENT_LABEL + "=1"), 30);
        if (out == null || out.isBlank()) {
            return List.of();
        }
        List<String> ids = out.lines().map(String::strip).filter(s -> !s.isEmpty()).toList();
        List<Info> found = new ArrayList<>();
        for (String id : ids) {
            String line = DockerSandbox.output(List.of(docker, "inspect", "--format",
                    "{{.Name}}|{{.State.Status}}|{{index .Config.Labels \"" + SANDBOX_LABEL + "\"}}|{{index .Config.Labels \""
                            + KEY_LABEL + "\"}}", id), 30);
            if (line == null) {
                continue;
            }
            String[] p = line.split("\\|", -1);
            if (p.length < 4 || p[2].isBlank() || p[3].isBlank()) {
                continue;
            }
            String key = p[3].strip();
            if (!validKey(key)) {
                log.warn("persistent sandbox container {} has an unsafe key: ignored", p[0]);
                continue;
            }
            Path base = sandboxes.resolve(key);
            String status = "running".equals(p[1].strip()) ? com.superagent.core.sandbox.Sandbox.STATUS_RUNNING : com.superagent.core.sandbox.Sandbox.STATUS_STOPPED;
            found.add(new Info(p[2].strip(), p[0].strip().replaceFirst("^/", ""), base.resolve("work").toString(),
                    base.resolve("home").toString(), status, null, null, null));
        }
        return found;
    }

    @Override
    public Info stats(Spec spec) throws IOException {
        validate(spec);
        String name = name(spec);
        String status = status(name);
        if (status == null) {
            throw new java.io.FileNotFoundException("no sandbox " + spec.sandbox() + " on this Worker");
        }
        Info base = info(spec, name, status);
        if (!"running".equals(status)) {
            return base;
        }
        Double cpu = null;
        Long mem = null;
        String stats = DockerSandbox.output(List.of(docker, "stats", "--no-stream", "--format",
                "{{.CPUPerc}}|{{.MemUsage}}", name), 30);
        if (stats != null && !stats.isBlank()) {
            String[] p = stats.strip().split("\\|", -1);
            if (p.length >= 2) {
                cpu = percent(p[0]);
                mem = megabytes(p[1].split("/")[0].strip());
            }
        }
        long disk = directoryMb(work(spec)) + directoryMb(home(spec));
        return new Info(base.sandbox(), base.container(), base.volume(), base.home(), base.status(), cpu, mem, disk);
    }

    @Override
    public Runnable confine(ProcessBuilder pb, String container, Integer maxRuns) {
        java.util.concurrent.atomic.AtomicInteger count = running.computeIfAbsent(container,
                k -> new java.util.concurrent.atomic.AtomicInteger());
        if (maxRuns != null && count.incrementAndGet() > maxRuns) {
            count.decrementAndGet();
            throw new IllegalStateException("sandbox " + container + " is at its concurrent-run limit (" + maxRuns
                    + "): wait for a run to end");
        }
        if (maxRuns == null) {
            count.incrementAndGet();
        }
        java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable release = () -> {
            if (released.compareAndSet(false, true)) {
                count.decrementAndGet();
            }
        };
        try {
            return confine(pb, container, release);
        } catch (RuntimeException e) {
            release.run();
            throw e;
        }
    }

    private Runnable confine(ProcessBuilder pb, String container, Runnable release) {
        List<String> cmd = List.copyOf(pb.command());
        Map<String, String> env = new LinkedHashMap<>(pb.environment());
        String pidFile = "/tmp/sa-" + UUID.randomUUID() + ".pid";
        List<String> exec = new ArrayList<>(List.of(docker, "exec", "-i", "--user", user));
        if (pb.directory() != null) {
            exec.addAll(List.of("-w", pb.directory().toPath().toString()));
        }
        Map<String, String> pass = new LinkedHashMap<>();
        env.forEach((k, v) -> {
            if (v == null || !ENV_NAME.matcher(k).matches() || k.startsWith("DOCKER_") || "TMPDIR".equals(k)) {
                return;
            }
            if ("PATH".equals(k)) {
                // Paths only, passed to the container directly: not through the docker CLI's own environment.
                exec.addAll(List.of("-e", "PATH=" + v));
            } else if (!unsafeEnvName(k)) {
                pass.put(k, v);
            }
            // Variables that affect the docker CLI itself (LD_*, DYLD_*, NODE_*, …) never go into its environment.
        });
        pass.keySet().stream().sorted().forEach(k -> exec.addAll(List.of("-e", k)));
        exec.addAll(List.of("-e", "TMPDIR=/tmp", container,
                "/bin/sh", "-c", "echo $$ > " + pidFile + "; exec \"$@\"", "sh"));
        exec.addAll(cmd);
        pb.command(exec);
        pb.environment().clear();
        pb.environment().putAll(cliEnv());
        pb.environment().putAll(pass);
        return () -> {
            try {
                run(List.of(docker, "exec", container, "/bin/sh", "-c",
                        "kill -9 $(cat " + pidFile + ") 2>/dev/null || true"), client, 15_000);
            } catch (IOException ignored) {
                // the sandbox or the connection is gone: nothing left to end
            } finally {
                release.run();
            }
        };
    }

    /** Refuses to start or run more in a sandbox whose volumes are over its disk limit; resetting it clears them. */
    private void checkDisk(Spec spec, Path work, Path home) throws IOException {
        long usedMb = directoryMb(work) + directoryMb(home);
        long limitMb = spec.diskGb() * 1024L;
        if (usedMb > limitMb) {
            throw new IOException("sandbox " + spec.sandbox() + " uses " + usedMb + " MB, over its limit of "
                    + spec.diskGb() + " GB: reset it to clear its data");
        }
    }

    private void create(Spec spec, String name, Path work, Path home) throws IOException {
        List<String> cmd = createCommand(spec, name, work, home);
        Run r = run(cmd, client, 120_000);
        if (r.exitCode() != 0) {
            throw new IOException("could not create sandbox " + spec.sandbox() + ": " + r.stderr().strip());
        }
    }

    /** {@code docker create} for a persistent sandbox, with its limits, mounts and the entry that keeps it alive. */
    List<String> createCommand(Spec spec, String name, Path work, Path home) {
        List<String> args = new ArrayList<>(List.of(docker, "create", "--init", "--name", name,
                "--label", DockerSandbox.OWNER + "=" + owner,
                "--label", PERSISTENT_LABEL + "=1",
                "--label", SANDBOX_LABEL + "=" + spec.sandbox(),
                "--label", KEY_LABEL + "=" + spec.key(),
                "--user", user, "--network", "none", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--pids-limit", limits.pids(), "--cpus", cpus(spec.cpus()),
                "--memory", spec.memoryMb() + "m", "--memory-swap", spec.memoryMb() + "m",
                "--ulimit", "nofile=" + limits.nofile() + ":" + limits.nofile(),
                "--tmpfs", "/tmp:size=" + limits.tmpMb() + "m",
                "-e", "TMPDIR=/tmp", "-e", "HOME=" + home,
                "-e", "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "-w", work.toString()));
        if (runtime != null) {
            args.addAll(List.of("--runtime", runtime));
        }
        Path java = Path.of(System.getProperty("java.home"));
        List<RunView.Mount> mounts = new ArrayList<>(RunView.persistent(work, home, dir, java, egress != null));
        Path runtimeNode = dataDir.resolve("runtime");
        if (Files.isDirectory(runtimeNode)) {
            mounts.add(new RunView.Mount(runtimeNode, runtimeNode, false));
        }
        for (RunView.Mount m : DockerSandbox.mounts(mounts)) {
            args.addAll(m.isEmpty() ? List.of("--tmpfs", m.target().toString())
                    : List.of("-v", m.source() + ":" + m.target() + (m.writable() ? "" : ":ro")));
        }
        args.add(DockerSandbox.IMAGE);
        args.addAll(entry(java));
        return args;
    }

    /** What keeps the container alive: the relay (to the Worker's own services) then sleep, or sleep alone. */
    private List<String> entry(Path java) {
        Sandbox.Egress e = egress;
        if (e == null) {
            return List.of("/bin/sleep", "infinity");
        }
        List<String> args = new ArrayList<>(List.of(java.resolve("bin/java").toString(), "-XX:+UseSerialGC",
                "-XX:TieredStopAtLevel=1", "-Xmx32m", "-XX:-UsePerfData", "-XX:+DisplayVMOutputToStderr", "-cp",
                DockerSandbox.INSIDE + "/classes", RunRelay.class.getName(), DockerSandbox.INSIDE + "/bridge.sock",
                String.join(",", e.ports().stream().sorted().map(String::valueOf).toList()), "--",
                "/bin/sleep", "infinity"));
        return args;
    }

    private String status(String name) {
        return DockerSandbox.output(List.of(docker, "container", "inspect", "--format", "{{.State.Status}}", name), 15);
    }

    private Info info(Spec spec, String name, String dockerStatus) {
        Path base = sandboxes.resolve(spec.key());
        String status = "running".equals(dockerStatus) ? com.superagent.core.sandbox.Sandbox.STATUS_RUNNING : com.superagent.core.sandbox.Sandbox.STATUS_STOPPED;
        return new Info(spec.sandbox(), name, base.resolve("work").toString(), base.resolve("home").toString(), status,
                null, null, null);
    }

    private void validate(Spec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("spec is required");
        }
        if (spec.sandbox() == null || !NAME.matcher(spec.sandbox()).matches()) {
            throw new IllegalArgumentException("not a sandbox id: " + spec.sandbox());
        }
        if (!validKey(spec.key())) {
            throw new IllegalArgumentException("not a sandbox directory key: " + spec.key());
        }
        if (spec.isolation() == null || !spec.isolation().equals(isolation)) {
            throw new IllegalArgumentException("this driver runs " + isolation + ", not " + spec.isolation());
        }
        if (!(spec.cpus() >= 0.5 && spec.cpus() <= 64)) {
            throw new IllegalArgumentException("cpus out of range: " + spec.cpus());
        }
        if (spec.memoryMb() < 256 || spec.memoryMb() > 65536) {
            throw new IllegalArgumentException("memoryMb out of range: " + spec.memoryMb());
        }
        if (spec.diskGb() < 1 || spec.diskGb() > 1024) {
            throw new IllegalArgumentException("diskGb out of range: " + spec.diskGb());
        }
    }

    static boolean validKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String[] parts = key.split("/", -1);
        if (parts.length < 2 || parts.length > 4) {
            return false;
        }
        for (String p : parts) {
            if (!NAME.matcher(p).matches() || ".".equals(p) || "..".equals(p)) {
                return false;
            }
        }
        return true;
    }

    private Path work(Spec spec) {
        return sandboxes.resolve(spec.key()).resolve("work");
    }

    private Path home(Spec spec) {
        return sandboxes.resolve(spec.key()).resolve("home");
    }

    private static String name(Spec spec) {
        return PREFIX + spec.sandbox();
    }

    private static String cpus(double cpus) {
        return cpus == Math.rint(cpus) ? String.valueOf((long) cpus) : String.valueOf(cpus);
    }

    /** Runs docker to its end, capturing its output; {@code timeoutMillis} 0: no limit. */
    private record Run(int exitCode, String stdout, String stderr) {
    }

    private Run run(List<String> cmd, Map<String, String> env, long timeoutMillis) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        // The docker CLI gets only what it needs itself (its daemon's settings, HOME): never the run's whole
        // environment, which would act on the CLI process (LD_PRELOAD, NODE_OPTIONS, …) as well as the container.
        pb.environment().clear();
        pb.environment().putAll(cliEnv());
        if (env != null && !env.isEmpty()) {
            pb.environment().putAll(env);
        }
        Process p = pb.start();
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        Thread to = Thread.ofVirtual().start(() -> pump(p.getInputStream(), out));
        Thread te = Thread.ofVirtual().start(() -> pump(p.getErrorStream(), err));
        try {
            if (timeoutMillis > 0) {
                if (!p.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly();
                    throw new IOException("timed out after " + timeoutMillis + " ms: " + String.join(" ", cmd.subList(0, Math.min(3, cmd.size()))));
                }
            } else {
                p.waitFor();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new java.io.InterruptedIOException("interrupted");
        }
        try {
            to.join(5000);
            te.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new Run(p.exitValue(), out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** The docker CLI's own minimal environment: its daemon and config settings, and HOME so it finds ~/.docker. */
    private Map<String, String> cliEnv() {
        Map<String, String> env = new LinkedHashMap<>(client);
        String home = System.getProperty("user.home");
        if (home != null && !home.isBlank()) {
            env.putIfAbsent("HOME", home);
        }
        return env;
    }

    /** Names that would act on the docker CLI process itself (dynamic loader, interpreters, shell startup) if set there. */
    static boolean unsafeEnvName(String k) {
        return k.startsWith("LD_") || k.startsWith("DYLD_") || k.startsWith("NODE_") || k.startsWith("PYTHON")
                || k.startsWith("PERL") || k.startsWith("RUBY") || "BASH_ENV".equals(k) || "ENV".equals(k)
                || "IFS".equals(k) || "GCONV_PATH".equals(k);
    }

    private static void pump(InputStream in, ByteArrayOutputStream out) {
        byte[] buf = new byte[8192];
        try (in) {
            for (int n; (n = in.read(buf)) >= 0; ) {
                synchronized (out) {
                    int room = MAX_OUTPUT - out.size();
                    if (room > 0) {
                        out.write(buf, 0, Math.min(n, room));
                    }
                }
            }
        } catch (IOException ignored) {
            // the process ended
        }
    }

    private static Double percent(String s) {
        try {
            return Double.parseDouble(s.strip().replace("%", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Docker's human size ("12.3MiB") as MB. */
    static Long megabytes(String s) {
        java.util.regex.Matcher m = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*([A-Za-z]+)").matcher(s);
        if (!m.find()) {
            return null;
        }
        double v = Double.parseDouble(m.group(1));
        String unit = m.group(2).toLowerCase(java.util.Locale.ROOT);
        double mb = switch (unit) {
            case "b" -> v / (1024 * 1024);
            case "kib", "kb" -> v / 1024;
            case "mib", "mb" -> v;
            case "gib", "gb" -> v * 1024;
            case "tib", "tb" -> v * 1024 * 1024;
            default -> 0;
        };
        return Math.round(mb);
    }

    private static long directoryMb(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (var walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).mapToLong(p -> {
                try {
                    return Files.size(p);
                } catch (IOException e) {
                    return 0;
                }
            }).sum() / (1024 * 1024);
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }
}
