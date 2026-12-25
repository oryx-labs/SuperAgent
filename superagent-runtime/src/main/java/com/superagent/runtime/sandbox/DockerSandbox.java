package com.superagent.runtime.sandbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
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
 * The run's view made with Docker: a container per run, from an empty image this Worker builds itself
 * ({@code FROM scratch}, nothing pulled), with only the run's mounts: the programs are this machine's own, as under
 * bubblewrap. On top it has what a container gives: no capabilities, no new privileges, a process limit, the Worker's
 * user. Secrets in the environment reach it by name only ({@code -e NAME}), never on the command line.
 *
 * <p>The container has no network (12-06 §6.3). What it reaches are the Worker's own services — model gateway, file
 * MCP, the egress proxy, the only way out — at the very addresses the run was given: a {@link RunRelay} started first
 * in the container listens on those loopback ports and carries each connection over a Unix socket to the Worker's
 * {@link PortBridge}. That needs no route between the container and the Worker (Docker Desktop's "host" network is its
 * VM's, not this machine's), only a shared file.
 */
final class DockerSandbox implements Sandbox {

    private static final Logger log = LoggerFactory.getLogger(DockerSandbox.class);

    static final String IMAGE = "superagent-run:1";
    /** Where the Worker's sandbox directory (its bridge socket, the relay's class) is in a container. */
    static final String INSIDE = "/run/superagent";
    static final String OWNER = "org.superagent.sandbox.owner";
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /** The Docker runtime gVisor registers itself as ({@code --runtime runsc}). */
    static final String GVISOR_RUNTIME = "runsc";
    /** The Docker runtime Kata registers itself as ({@code --runtime kata}): a microVM per run. */
    static final String MICROVM_RUNTIME = "kata";

    /** Where a warm container's slot directory (its run spec) is in a container. */
    static final String SLOT = "/run/superagent-slot";
    static final String WARM_PREFIX = "superagent-warm-";
    static final String WARM_LABEL = "org.superagent.sandbox.warm";
    /** How many warm containers a sandbox keeps (its deployment's {@code SUPERAGENT_SANDBOX_WARM_POOL}); 0 turns it off. */
    static final String WARM_POOL_ENV = "SUPERAGENT_SANDBOX_WARM_POOL";
    static final int DEFAULT_WARM_POOL = 2;
    static final java.time.Duration WARM_TTL = java.time.Duration.ofMinutes(30);

    /** Defaults for one run container: 2 cores, 2 GB of memory and no swap, 512 processes, 4096 open files, 512 MB /tmp. */
    static final String DEFAULT_CPUS = "2", DEFAULT_MEMORY_MB = "2048", DEFAULT_PIDS = "512",
            DEFAULT_NOFILE = "4096", DEFAULT_TMP_MB = "512";

    /** Resource limits of one run container (cgroups), from the deployment or the defaults above. */
    record Limits(String cpus, String memoryMb, String pids, String nofile, String tmpMb) {
        static Limits of(java.util.Map<String, String> env) {
            return new Limits(positive(env.get("SUPERAGENT_SANDBOX_CPUS"), DEFAULT_CPUS),
                    positive(env.get("SUPERAGENT_SANDBOX_MEMORY_MB"), DEFAULT_MEMORY_MB),
                    positive(env.get("SUPERAGENT_SANDBOX_PIDS"), DEFAULT_PIDS),
                    positive(env.get("SUPERAGENT_SANDBOX_NOFILE"), DEFAULT_NOFILE),
                    positive(env.get("SUPERAGENT_SANDBOX_TMP_MB"), DEFAULT_TMP_MB));
        }

        private static String positive(String value, String fallback) {
            if (value == null || value.isBlank()) {
                return fallback;
            }
            String v = value.strip();
            return v.matches("[0-9]+(\\.[0-9]+)?") && Double.parseDouble(v) > 0 ? v : fallback;
        }
    }

    private final Limits limits = Limits.of(System.getenv());

    private final String docker;
    private final Path dir; // the Worker's sandbox directory: <data-dir>/sandbox
    private final Path warmDir; // warm containers' slot directories: <data-dir>/warm (outside the sandbox dir runs see)
    private final String owner;
    private final String user;
    private final Map<String, String> client; // what the docker client itself needs: its config, its daemon
    private final String isolation; // docker or gvisor
    private final String runtime; // the container runtime flag value; null: Docker's default (runc)
    private volatile Egress egress;
    private PortBridge bridge;
    private final Map<String, DomainRelay> domains = new java.util.concurrent.ConcurrentHashMap<>();

    /** One security domain's own relay: its egress, its bridge directory and socket. */
    private record DomainRelay(Egress egress, Path dir, PortBridge bridge) {
    }
    private final WarmPool warm;
    private final java.util.concurrent.ExecutorService warmer;
    private final DockerPersistentSandboxes persistent;

    DockerSandbox(String docker, Path dataDir, String user, Map<String, String> client) {
        this(docker, dataDir, user, client, "docker", null);
    }

    DockerSandbox(String docker, Path dataDir, String user, Map<String, String> client, String isolation,
                  String runtime) {
        this.docker = docker;
        this.dir = dataDir.toAbsolutePath().normalize().resolve("sandbox");
        this.warmDir = dataDir.toAbsolutePath().normalize().resolve("warm");
        this.owner = dataDir.toAbsolutePath().normalize().toString();
        this.user = user;
        this.client = client;
        this.isolation = isolation;
        this.runtime = runtime;
        this.warm = new WarmPool(warmPoolSize(System.getenv(WARM_POOL_ENV)), WARM_TTL);
        this.warmer = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "sandbox-warm-pool");
            t.setDaemon(true);
            return t;
        });
        this.persistent = new DockerPersistentSandboxes(docker, dataDir, user, client, isolation, runtime);
    }

    private static int warmPoolSize(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_WARM_POOL;
        }
        try {
            return Math.max(0, Integer.parseInt(raw.strip()));
        } catch (NumberFormatException e) {
            log.warn("{}={} is not a number: keeping {}", WARM_POOL_ENV, raw, DEFAULT_WARM_POOL);
            return DEFAULT_WARM_POOL;
        }
    }

    /** Docker as found here, its image made, and what this Worker left running last time removed. */
    static DockerSandbox start(Path dataDir) {
        return start(dataDir, "docker");
    }

    /**
     * Starts the Docker-backed driver for {@code isolation}: {@code docker} (runC), {@code gvisor} (the same image,
     * mounts and relay, run by {@code runsc}) or {@code microvm} (the same, run by Kata: a microVM per run, needing
     * {@code /dev/kvm}). The runtime must be registered with Docker.
     */
    static DockerSandbox start(Path dataDir, String isolation) {
        String level = com.superagent.core.worker.IsolationLevel.of(isolation);
        if (level == null) {
            level = "docker";
        }
        String runtime = switch (level) {
            case "gvisor" -> GVISOR_RUNTIME;
            case "microvm" -> MICROVM_RUNTIME;
            default -> null;
        };
        String docker = onPath("docker");
        if (docker == null || run(List.of(docker, "version", "--format", "{{.Server.Version}}"), null, 30) != 0) {
            throw new IllegalStateException("--sandbox " + level + ", but Docker isn't usable here: install it, "
                    + "start its daemon, and let this Worker's user use it");
        }
        if (runtime != null && !hasRuntime(docker, runtime)) {
            throw new IllegalStateException("--sandbox " + level + ", but Docker has no " + runtime + " runtime: install "
                    + ("gvisor".equals(level) ? "runsc and register it with Docker (runsc install)"
                            : "Kata (kata-runtime) and register it with Docker"));
        }
        if ("microvm".equals(level) && !Files.exists(Path.of("/dev/kvm"))) {
            throw new IllegalStateException("--sandbox microvm, but this machine has no /dev/kvm: a microVM needs it "
                    + "(a physical host or a VM with nested virtualisation)");
        }
        if (run(List.of(docker, "image", "inspect", IMAGE), null, 30) != 0
                && run(List.of(docker, "build", "-q", "-t", IMAGE, "-"),
                "FROM scratch\nLABEL org.superagent.sandbox=1\n", 120) != 0) {
            throw new IllegalStateException("--sandbox " + level + ", but its empty image " + IMAGE + " couldn't be built");
        }
        DockerSandbox box = new DockerSandbox(docker, dataDir, user(), client(), level, runtime);
        box.removeLeftovers();
        return box;
    }

    /** Whether {@code docker} has the runtime {@code name} registered (its {@code docker info} output names it). */
    static boolean hasRuntime(String docker, String name) {
        String info = output(List.of(docker, "info", "--format", "{{json .Runtimes}}"), 30);
        return info != null && info.contains("\"" + name + "\"");
    }

    @Override
    public String isolation() {
        return isolation;
    }

    @Override
    public com.superagent.core.sandbox.SandboxDriver persistent() {
        return persistent;
    }

    /** The bridge opened and the relay's class put where containers find it. */
    @Override
    public synchronized void egress(Egress egress) {
        try {
            Path classes = dir.resolve("classes");
            for (Class<?> c : List.of(RunRelay.class, RunEntry.class, RunSpec.class)) {
                copyClass(c, classes);
            }
            if (bridge != null) {
                bridge.close();
            }
            bridge = PortBridge.start(dir.resolve("bridge.sock"), egress.ports());
            this.egress = egress;
            persistent.egress(egress);
        } catch (IOException e) {
            throw new IllegalStateException("--sandbox docker, but its runs' bridge couldn't open in " + dir
                    + " (a Unix socket path is at most 107 bytes): " + e.getMessage(), e);
        }
    }

    /**
     * A security domain's own way out: its own bridge directory and socket, holding only its ports, so a container of
     * this domain gets a socket of its own and can reach neither another domain's proxy nor its files.
     */
    @Override
    public synchronized void domainEgress(String domain, Egress egress) {
        try {
            Path d = dir.resolve("domain-" + domainDir(domain));
            Path classes = d.resolve("classes");
            for (Class<?> c : List.of(RunRelay.class, RunEntry.class, RunSpec.class)) {
                copyClass(c, classes);
            }
            DomainRelay old = domains.remove(domain);
            if (old != null) {
                old.bridge().close();
            }
            PortBridge b = PortBridge.start(d.resolve("bridge.sock"), egress.ports());
            domains.put(domain, new DomainRelay(egress, d, b));
        } catch (IOException e) {
            throw new IllegalStateException("--sandbox docker, but the egress of security domain " + domain
                    + " couldn't open in " + dir + ": " + e.getMessage(), e);
        }
    }

    /** A short stable directory name for a domain (its own characters may not suit a path). */
    static String domainDir(String domain) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(domain.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return Integer.toHexString(domain.hashCode());
        }
    }

    private DomainRelay relay(String domain) {
        return domain == null ? null : domains.get(domain);
    }

    /** One of our classes beside the others, as a file containers run on their own JVM (single class, no nested). */
    static void copyClass(Class<?> c, Path classesDir) throws IOException {
        Path classFile = classesDir.resolve(c.getName().replace('.', '/') + ".class");
        Files.createDirectories(classFile.getParent());
        try (var in = c.getResourceAsStream(c.getSimpleName() + ".class")) {
            if (in == null) {
                throw new IOException("the class " + c.getName() + " isn't on the classpath");
            }
            Files.write(classFile, in.readAllBytes());
        }
    }

    @Override
    public Runnable confine(ProcessBuilder pb, Path workdir, List<String> writable) {
        DomainRelay domain = relay(Sandbox.domain());
        Egress e = domain != null ? domain.egress() : egress;
        Path d = domain != null ? domain.dir() : dir;
        if (e != null) {
            Sandbox.proxyEnv(pb.environment(), e);
        }
        List<String> cmd = List.copyOf(pb.command());
        Map<String, String> env = new LinkedHashMap<>(pb.environment());
        env.put("TMPDIR", "/tmp"); // as cold runs get it (--tmpfs /tmp); the warm entry sets it this way too
        if (e != null && warm.max() > 0) {
            Runnable fromWarm = warmRun(pb, cmd, env, workdir, writable, e, d);
            if (fromWarm != null) {
                return fromWarm;
            }
        }
        String name = "superagent-run-" + UUID.randomUUID();
        pb.command(command(name, cmd, env, workdir, writable, e, d));
        pb.environment().putAll(client);
        if (e != null && warm.max() > 0) {
            offerWarm(cmd, env, workdir, writable, e, d);
        }
        return () -> run(List.of(docker, "rm", "-f", name), null, 30);
    }

    /**
     * Starts {@code pb} in a warm container made ahead for this shape of run: its command and environment go into the
     * container's slot as a run spec, and {@code docker start} runs its entry ({@link RunEntry}). Null when none is
     * ready (the run starts cold).
     */
    private Runnable warmRun(ProcessBuilder pb, List<String> cmd, Map<String, String> env, Path workdir,
                             List<String> writable, Egress e, Path d) {
        List<RunView.Mount> mounts = mountsFor(cmd, env, workdir, writable, e, d);
        String key = poolKey(mounts, workdir, e);
        removeExpiredWarm();
        WarmPool.Entry entry = warm.take(key);
        while (entry != null && !"created".equals(output(List.of(docker, "container", "inspect", "--format",
                "{{.State.Status}}", entry.name()), 15))) {
            discard(entry);
            entry = warm.take(key);
        }
        if (entry == null) {
            return null;
        }
        try {
            writeSpec(entry.slot().resolve("spec"), workdir, cmd, env);
        } catch (IOException ex) {
            log.debug("warm container {} couldn't take its run spec: {}", entry.name(), ex.getMessage());
            discard(entry);
            return null;
        }
        pb.command(List.of(docker, "start", "-a", "-i", entry.name()));
        pb.environment().clear();
        pb.environment().putAll(client);
        offerWarm(cmd, env, workdir, writable, e, d); // one ready for the next run of this shape
        WarmPool.Entry taken = entry;
        return () -> {
            run(List.of(docker, "rm", "-f", taken.name()), null, 30);
            deleteTree(taken.slot());
        };
    }

    /** Makes one container ahead for runs shaped like this one (same mounts, workdir, runtime). */
    private void offerWarm(List<String> cmd, Map<String, String> env, Path workdir, List<String> writable,
                           Egress e, Path d) {
        if (e == null || warm.max() <= 0) {
            return;
        }
        List<RunView.Mount> mounts = mountsFor(cmd, env, workdir, writable, e, d);
        String key = poolKey(mounts, workdir, e);
        removeExpiredWarm();
        if (warm.size() >= warm.max()) {
            return;
        }
        warmer.submit(() -> {
            Path slot = warmDir.resolve("slot-" + UUID.randomUUID());
            try {
                Files.createDirectories(slot);
                String name = WARM_PREFIX + UUID.randomUUID();
                if (run(createCommand(name, slot, mounts, workdir, e), null, 60) != 0) {
                    deleteTree(slot);
                    return;
                }
                warm.put(new WarmPool.Entry(key, name, slot, System.currentTimeMillis())).forEach(this::discard);
            } catch (IOException | RuntimeException ex) {
                log.debug("couldn't make a warm run container: {}", ex.toString());
            }
        });
    }

    /** How many warm containers are ready to start; one being made counts only once its {@code docker create} is back. */
    int warmReady() {
        return warm.size();
    }

    /** {@code docker create} of a warm container: the run's mounts and limits; its entry reads the run from its slot. */
    private List<String> createCommand(String name, Path slot, List<RunView.Mount> mounts, Path workdir, Egress e) {
        List<String> args = new ArrayList<>(List.of(docker, "create", "--rm", "-i", "--init", "--name", name,
                "--label", OWNER + "=" + owner, "--label", WARM_LABEL + "=1", "--user", user, "--network", "none",
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--pids-limit", limits.pids(), "--cpus", limits.cpus(),
                "--memory", limits.memoryMb() + "m", "--memory-swap", limits.memoryMb() + "m",
                "--ulimit", "nofile=" + limits.nofile() + ":" + limits.nofile(),
                "--tmpfs", "/tmp:size=" + limits.tmpMb() + "m", "-e", "TMPDIR=/tmp", "-w", workdir.toString()));
        if (runtime != null) {
            args.addAll(List.of("--runtime", runtime));
        }
        for (RunView.Mount m : mounts) {
            args.addAll(m.isEmpty() ? List.of("--tmpfs", m.target().toString())
                    : List.of("-v", m.source() + ":" + m.target() + (m.writable() ? "" : ":ro")));
        }
        args.addAll(List.of("-v", slot + ":" + SLOT));
        Path java = Path.of(System.getProperty("java.home"));
        args.addAll(List.of(IMAGE, java.resolve("bin/java").toString(), "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1",
                "-Xmx32m", "-XX:-UsePerfData", "-XX:+DisplayVMOutputToStderr", "-cp", INSIDE + "/classes",
                RunEntry.class.getName(), SLOT, INSIDE + "/bridge.sock",
                String.join(",", e.ports().stream().sorted().map(String::valueOf).toList())));
        return args;
    }

    /** The mounts a run's container gets: the run's view plus the Worker's sandbox directory and JVM when relayed. */
    private List<RunView.Mount> mountsFor(List<String> cmd, Map<String, String> env, Path workdir,
                                          List<String> writable, Egress e, Path d) {
        RunView view = RunView.of(cmd, env, workdir, writable);
        List<RunView.Mount> extra = new ArrayList<>();
        Path java = Path.of(System.getProperty("java.home"));
        if (e != null) {
            extra.add(new RunView.Mount(d, Path.of(INSIDE), false));
            extra.add(new RunView.Mount(java, java, false));
        }
        return mounts(view, extra);
    }

    /** What a warm container keeps: the same mounts, working directory, runtime and relay ports. */
    private String poolKey(List<RunView.Mount> mounts, Path workdir, Egress e) {
        StringBuilder sb = new StringBuilder(isolation).append('\n').append(runtime).append('\n').append(workdir);
        if (e != null) {
            sb.append('\n').append(String.join(",", e.ports().stream().sorted().map(String::valueOf).toList()));
        }
        for (RunView.Mount m : mounts) {
            sb.append('\n').append(m.isEmpty() ? "" : m.source()).append('\t').append(m.target()).append('\t')
                    .append(m.writable());
        }
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            return sb.toString();
        }
    }

    /** The run's working directory, command and environment for its container's entry, readable only by this user. */
    static void writeSpec(Path spec, Path workdir, List<String> cmd, Map<String, String> env) throws IOException {
        Files.createDirectories(spec.getParent());
        Path tmp = spec.resolveSibling("spec.tmp");
        Files.writeString(tmp, RunSpec.encode(workdir, cmd, env), StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(tmp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
            // not a POSIX filesystem: the data directory's own permissions stand
        }
        Files.move(tmp, spec, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    private void removeExpiredWarm() {
        warm.expire(System.currentTimeMillis()).forEach(this::discard);
    }

    private void discard(WarmPool.Entry e) {
        run(List.of(docker, "rm", "-f", e.name()), null, 30);
        deleteTree(e.slot());
    }

    static void deleteTree(Path dir) {
        try {
            if (Files.exists(dir)) {
                com.superagent.runtime.cli.CliHomes.deleteTree(dir);
            }
        } catch (IOException ignored) {
            // swept with the warm directory at the next start
        }
    }

    List<String> command(String name, List<String> cmd, Map<String, String> env, Path workdir, List<String> writable,
                         Egress egress, Path relayDir) {
        RunView view = RunView.of(cmd, env, workdir, writable);
        List<RunView.Mount> extra = new ArrayList<>();
        Path java = Path.of(System.getProperty("java.home"));
        if (egress != null) {
            extra.add(new RunView.Mount(relayDir, Path.of(INSIDE), false));
            extra.add(new RunView.Mount(java, java, false));
        }
        List<String> args = new ArrayList<>(List.of(docker, "run", "--rm", "-i", "--init", "--name", name,
                "--label", OWNER + "=" + owner, "--user", user, "--network", "none",
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--pids-limit", limits.pids(), "--cpus", limits.cpus(),
                "--memory", limits.memoryMb() + "m", "--memory-swap", limits.memoryMb() + "m",
                "--ulimit", "nofile=" + limits.nofile() + ":" + limits.nofile(),
                "--tmpfs", "/tmp:size=" + limits.tmpMb() + "m", "-e", "TMPDIR=/tmp", "-w", view.workdir.toString()));
        if (runtime != null) {
            args.addAll(List.of("--runtime", runtime));
        }
        for (RunView.Mount m : mounts(view, extra)) {
            args.addAll(m.isEmpty() ? List.of("--tmpfs", m.target().toString())
                    : List.of("-v", m.source() + ":" + m.target() + (m.writable() ? "" : ":ro")));
        }
        env.keySet().stream().sorted()
                .filter(k -> NAME.matcher(k).matches() && !k.startsWith("DOCKER_") && !k.equals("TMPDIR"))
                .forEach(k -> args.addAll(List.of("-e", k)));
        args.add(IMAGE);
        if (egress != null) {
            args.addAll(List.of(java.resolve("bin/java").toString(), "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1",
                    "-Xmx32m", "-XX:-UsePerfData", "-XX:+DisplayVMOutputToStderr", "-cp", INSIDE + "/classes",
                    RunRelay.class.getName(), INSIDE + "/bridge.sock",
                    String.join(",", egress.ports().stream().sorted().map(String::valueOf).toList()), "--"));
        }
        args.addAll(cmd);
        return args;
    }

    /**
     * The view's mounts as Docker takes them: one per target (the later wins, as under bubblewrap), only what's there
     * (Docker would make a missing source as root), none with a {@code :} or {@code ,} it would misread. Not
     * {@code /sbin}: {@code --init} puts its reaper there (on most systems it's only a link to {@code /usr/sbin}).
     */
    static List<RunView.Mount> mounts(RunView view, List<RunView.Mount> extra) {
        List<RunView.Mount> all = new ArrayList<>(view.mounts);
        all.addAll(extra);
        return mounts(all);
    }

    /** As above, for a list of mounts not built from a run's view (a persistent sandbox's). */
    static List<RunView.Mount> mounts(List<RunView.Mount> all) {
        Map<Path, RunView.Mount> byTarget = new LinkedHashMap<>();
        for (RunView.Mount m : all) {
            String s = m.isEmpty() ? "" : m.source().toString(), t = m.target().toString();
            if ((m.isEmpty() || Files.exists(m.source())) && !t.equals("/sbin") && !s.contains(":") && !s.contains(",") && !t.contains(":") && !t.contains(",")) {
                byTarget.remove(m.target());
                byTarget.put(m.target(), m);
            }
        }
        return List.copyOf(byTarget.values());
    }

    /** Containers of this Worker that outlived it (it was killed, so the clients that would have removed them were). */
    private void removeLeftovers() {
        try {
            Process p = new ProcessBuilder(docker, "ps", "-aq", "--filter", "label=" + OWNER + "=" + owner,
                    "--filter", "label!=" + DockerPersistentSandboxes.PERSISTENT_LABEL)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            List<String> ids = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip).filter(s -> !s.isEmpty()).toList();
            p.waitFor(30, TimeUnit.SECONDS);
            if (!ids.isEmpty()) {
                List<String> rm = new ArrayList<>(List.of(docker, "rm", "-f"));
                rm.addAll(ids);
                run(rm, null, 60);
                log.info("Removed {} run container(s) left from this Worker's last start", ids.size());
            }
            deleteTree(warmDir); // warm containers' slots: their containers were among the leftovers
        } catch (IOException e) {
            log.warn("Couldn't list this Worker's leftover run containers: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The Worker's own user and group: what the run writes in its workspace stays the Worker's. */
    static String user() {
        try {
            Path self = Path.of("/proc/self");
            return Files.getAttribute(self, "unix:uid") + ":" + Files.getAttribute(self, "unix:gid");
        } catch (IOException | UnsupportedOperationException e) {
            throw new IllegalStateException("--sandbox docker needs a Unix user to run as", e);
        }
    }

    /** The docker client's own setup, kept whatever HOME the run is given. */
    static Map<String, String> client() {
        Map<String, String> c = new LinkedHashMap<>();
        for (String k : List.of("DOCKER_HOST", "DOCKER_CONTEXT", "DOCKER_CONFIG", "DOCKER_CERT_PATH", "DOCKER_TLS_VERIFY")) {
            String v = System.getenv(k);
            if (v != null) {
                c.put(k, v);
            }
        }
        Path config = Path.of(System.getProperty("user.home"), ".docker");
        if (!c.containsKey("DOCKER_CONFIG") && Files.isDirectory(config)) {
            c.put("DOCKER_CONFIG", config.toString());
        }
        return Map.copyOf(c);
    }

    static String onPath(String program) {
        for (String dir : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator)) {
            Path p = Path.of(dir.isEmpty() ? "." : dir, program);
            if (Files.isExecutable(p)) {
                return p.toAbsolutePath().toString();
            }
        }
        return null;
    }

    /** Runs a docker command and returns its output, or null when it failed or took too long. */
    static String output(List<String> cmd, int seconds) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            return p.exitValue() == 0 ? out : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Runs a docker command to its end; its exit code, or -1 when it couldn't run or took too long. */
    static int run(List<String> cmd, String stdin, int seconds) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            try (var in = p.getOutputStream()) {
                if (stdin != null) {
                    in.write(stdin.getBytes(StandardCharsets.UTF_8));
                }
            }
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return -1;
            }
            return p.exitValue();
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }
}
