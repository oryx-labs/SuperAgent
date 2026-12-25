package com.superagent.runtime.sandbox;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * The run's view made with bubblewrap: a fresh mount namespace with only its mounts, its own pid namespace, killed with
 * its parent. With the Worker's egress configured the run also gets a network namespace of its own
 * ({@code --unshare-net}) whose loopback only reaches the Worker's own services through a relay ({@link RunRelay} over
 * a Unix socket, as in Docker): the egress proxy, the file MCP and the model gateway. A program that ignores the proxy
 * then has nowhere else to go. Without egress (an employee's own computer that runs no containers) the network is
 * shared, as before.
 */
final class BwrapSandbox implements Sandbox {

    static final String INSIDE = "/run/superagent";

    private final String bwrap;
    private final Path dir; // the Worker's bwrap directory (bridge socket, relay class); null: no relay
    private volatile Egress egress;
    private PortBridge bridge;
    private final Map<String, DomainRelay> domains = new java.util.concurrent.ConcurrentHashMap<>();

    /** One security domain's own relay: its egress, its bridge directory and socket. */
    private record DomainRelay(Egress egress, Path dir, PortBridge bridge) {
    }

    BwrapSandbox(String bwrap) {
        this(bwrap, null);
    }

    BwrapSandbox(String bwrap, Path dataDir) {
        this.bwrap = bwrap;
        this.dir = dataDir == null ? null : dataDir.toAbsolutePath().normalize().resolve("bwrap");
    }

    @Override
    public synchronized void egress(Egress egress) {
        this.egress = egress;
        if (dir == null) {
            return;
        }
        try {
            DockerSandbox.copyClass(RunRelay.class, dir.resolve("classes"));
            if (bridge != null) {
                bridge.close();
            }
            bridge = PortBridge.start(dir.resolve("bridge.sock"), egress.ports());
        } catch (IOException e) {
            throw new IllegalStateException("--sandbox bwrap, but its runs' bridge couldn't open in " + dir
                    + " (a Unix socket path is at most 107 bytes): " + e.getMessage(), e);
        }
    }

    /** A security domain's own way out: its own bridge directory and socket, holding only its ports. */
    @Override
    public synchronized void domainEgress(String domain, Egress egress) {
        if (dir == null) {
            return;
        }
        try {
            Path d = dir.resolve("domain-" + DockerSandbox.domainDir(domain));
            DockerSandbox.copyClass(RunRelay.class, d.resolve("classes"));
            DomainRelay old = domains.remove(domain);
            if (old != null) {
                old.bridge().close();
            }
            PortBridge b = PortBridge.start(d.resolve("bridge.sock"), egress.ports());
            domains.put(domain, new DomainRelay(egress, d, b));
        } catch (IOException e) {
            throw new IllegalStateException("--sandbox bwrap, but the egress of security domain " + domain
                    + " couldn't open in " + dir + ": " + e.getMessage(), e);
        }
    }

    private DomainRelay relay() {
        String domain = Sandbox.domain();
        return domain == null ? null : domains.get(domain);
    }

    @Override
    public String isolation() {
        return "bwrap";
    }

    @Override
    public Runnable confine(ProcessBuilder pb, Path workdir, List<String> writable) {
        DomainRelay domain = relay();
        Egress e = domain != null ? domain.egress() : egress;
        if (e != null) {
            Sandbox.proxyEnv(pb.environment(), e);
        }
        pb.command(command(pb.command(), pb.environment(), workdir, writable));
        return () -> { };
    }

    List<String> command(List<String> cmd, Map<String, String> env, Path workdir, List<String> writable) {
        RunView view = RunView.of(cmd, env, workdir, writable);
        DomainRelay domain = relay();
        Egress e = domain != null ? domain.egress() : egress;
        Path relayDir = domain != null ? domain.dir() : dir;
        boolean relay = e != null && relayDir != null;
        List<String> args = new ArrayList<>(List.of(bwrap, "--die-with-parent", "--new-session",
                "--unshare-pid", "--unshare-ipc", "--unshare-uts", "--unshare-cgroup-try",
                "--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp", "--setenv", "TMPDIR", "/tmp"));
        if (relay) {
            args.add("--unshare-net");
        }
        for (RunView.Mount m : view.mounts) {
            if (m.isEmpty()) {
                args.addAll(List.of("--tmpfs", m.target().toString()));
            } else {
                args.addAll(List.of(m.writable() ? "--bind" : "--ro-bind-try", m.source().toString(), m.target().toString()));
            }
        }
        Path java = Path.of(System.getProperty("java.home"));
        if (relay) {
            // The relay's class and the Worker's socket, then the JVM that runs it (read-only, as in Docker).
            args.addAll(List.of("--ro-bind-try", relayDir.toString(), INSIDE));
            args.addAll(List.of("--ro-bind-try", java.toString(), java.toString()));
        }
        args.addAll(List.of("--chdir", view.workdir.toString(), "--"));
        if (relay) {
            args.addAll(List.of(java.resolve("bin/java").toString(), "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1",
                    "-Xmx32m", "-XX:-UsePerfData", "-XX:+DisplayVMOutputToStderr", "-cp", INSIDE + "/classes",
                    RunRelay.class.getName(), INSIDE + "/bridge.sock",
                    String.join(",", e.ports().stream().sorted().map(String::valueOf).toList()), "--"));
        }
        args.addAll(cmd);
        return args;
    }

    /** Whether bubblewrap can actually make a sandbox here (installed, and user namespaces allowed). */
    static boolean works(String bwrap) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) {
            return false;
        }
        try {
            Process p = new ProcessBuilder(bwrap, "--ro-bind", "/", "/", "--unshare-pid", "true")
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
