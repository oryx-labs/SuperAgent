package com.superagent.runtime.sandbox;

import com.superagent.core.worker.IsolationLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The sandbox drivers this Worker has, chosen with its {@code --sandbox}: {@code auto} (probes bubblewrap and Docker
 * and keeps every driver that works here; the default stays bubblewrap when it works, else none, with a warning),
 * {@code bwrap}, {@code docker}, {@code gvisor} or {@code microvm} (required: the Worker won't start without it),
 * {@code k8s} (one pod per run; the cluster's RuntimeClass picks gVisor, Kata or Docker's shared kernel), {@code wsl}
 * (Windows: bubblewrap inside a WSL2 distro, reported as {@code bwrap}), {@code off}.
 * Docker is never picked as the default by itself: a container per run is a choice — the operator asks for it with
 * the expected isolation level.
 *
 * <p>The control plane sends the level each run is expected to have; {@link #forLevel} gives its driver, and a Worker
 * that can't run that level refuses the run rather than falling back to a weaker one.
 */
public final class RunSandbox {

    private static final Logger log = LoggerFactory.getLogger(RunSandbox.class);

    /** Nothing confines the run. */
    public static final Sandbox OFF = new Sandbox() {
        @Override public String isolation() { return NONE; }
        @Override public Runnable confine(ProcessBuilder pb, Path workdir, List<String> writable) { return () -> { }; }
    };

    private static volatile Sandbox current = OFF;
    /** Whether the Worker's egress proxy is open ({@code *}): then a skip-permissions run loses its flag (M7). */
    private static volatile boolean egressOpen;
    /**
     * Whether the operator explicitly configured no sandbox ({@code off}/{@code none}): only then may a run go
     * unconfined (docs §5.5: "{@code none} 只能由运维显式配置"). Under {@code auto} with no driver found, the run is
     * refused — never downgraded.
     */
    private static volatile boolean unconfinedAllowed;
    /** Every level this Worker can run, and its driver. */
    private static volatile Map<String, Sandbox> drivers = Map.of(IsolationLevel.NONE, OFF);

    private RunSandbox() {
    }

    /** Whether the Worker's egress proxy lets any host through; false when closed (the default). */
    public static void egressOpen(boolean open) {
        egressOpen = open;
    }

    public static boolean egressOpen() {
        return egressOpen;
    }

    /** Whether the operator explicitly configured no sandbox ({@code off}/{@code none}). */
    public static boolean unconfinedAllowed() {
        return unconfinedAllowed;
    }

    /** For unit tests only: makes {@code sandbox} the current one (and its driver) so confined runs can start. */
    public static Sandbox install(Sandbox sandbox) {
        Sandbox old = current;
        Map<String, Sandbox> d = new LinkedHashMap<>(drivers);
        d.put(sandbox.isolation(), sandbox);
        drivers = Map.copyOf(d);
        current = sandbox;
        unconfinedAllowed = false;
        return old;
    }

    /** The sandbox this Worker started with (off in unit tests, and on the control plane, which runs nothing). */
    public static Sandbox current() {
        return current;
    }

    /** The levels this Worker can actually run, weakest first. */
    public static List<String> supported() {
        Map<String, Sandbox> d = drivers;
        return IsolationLevel.ALL.stream().filter(d::containsKey).toList();
    }

    /** The driver for {@code level}; null when this Worker cannot run that level. */
    public static Sandbox forLevel(String level) {
        String v = IsolationLevel.of(level);
        return v == null ? null : drivers.get(v);
    }

    /** The persistent sandbox driver for {@code level}; null when this Worker has none (no level, or a weak one). */
    public static com.superagent.core.sandbox.SandboxDriver persistent(String level) {
        Sandbox s = forLevel(level);
        return s == null ? null : s.persistent();
    }

    /** Every persistent sandbox driver this Worker has (across its strong isolation levels). */
    public static List<com.superagent.core.sandbox.SandboxDriver> persisting() {
        return drivers.values().stream().map(Sandbox::persistent).filter(java.util.Objects::nonNull).distinct().toList();
    }

    /** Every driver this Worker has (to give each the egress proxy and loopback ports). */
    public static List<Sandbox> all() {
        return List.copyOf(drivers.values());
    }

    /** Which levels were probed as usable on this machine (what it reports as its checks). */
    public static Map<String, Boolean> probes() {
        Map<String, Sandbox> d = drivers;
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String level : IsolationLevel.ALL) {
            if (!IsolationLevel.NONE.equals(level)) {
                out.put(level, d.containsKey(level));
            }
        }
        return out;
    }

    /** Chooses the drivers for {@code mode}; under Docker, this Worker's containers are named by {@code dataDir}. */
    public static Sandbox start(String mode, Path dataDir) {
        String m = mode == null ? "auto" : mode.strip().toLowerCase(Locale.ROOT);
        Map<String, Sandbox> found = new LinkedHashMap<>();
        Sandbox chosen;
        boolean allowUnconfined = false;
        switch (m) {
            case "off", "none", "false" -> {
                found.put(IsolationLevel.NONE, OFF);
                chosen = OFF;
                allowUnconfined = true;
                log.warn("Sandbox is OFF (configured explicitly): Agent runs are NOT sandboxed on this Worker.");
            }
            case "bwrap" -> {
                if (!BwrapSandbox.works("bwrap")) {
                    throw new IllegalStateException("--sandbox bwrap, but bubblewrap can't run here: install it, "
                            + "or allow unprivileged user namespaces");
                }
                chosen = new BwrapSandbox("bwrap", dataDir);
                found.put(IsolationLevel.BWRAP, chosen);
            }
            case "docker" -> {
                chosen = DockerSandbox.start(dataDir);
                found.put(IsolationLevel.DOCKER, chosen);
            }
            case "gvisor" -> {
                chosen = DockerSandbox.start(dataDir, "gvisor");
                found.put(IsolationLevel.GVISOR, chosen);
            }
            case "microvm" -> {
                chosen = DockerSandbox.start(dataDir, "microvm");
                found.put(IsolationLevel.MICROVM, chosen);
            }
            case "k8s", "kubernetes" -> {
                chosen = K8sSandbox.start(dataDir);
                found.put(chosen.isolation(), chosen);
            }
            case "wsl", "wsl2" -> {
                chosen = WslSandbox.start(dataDir);
                found.put(IsolationLevel.BWRAP, chosen);
            }
            default -> {
                // auto: keep every driver that works here; the default is bubblewrap when it works, else Docker.
                if (BwrapSandbox.works("bwrap")) {
                    Sandbox box = new BwrapSandbox("bwrap", dataDir);
                    found.put(IsolationLevel.BWRAP, box);
                    chosen = box;
                } else {
                    chosen = OFF;
                }
                try {
                    Sandbox docker = DockerSandbox.start(dataDir);
                    found.put(IsolationLevel.DOCKER, docker);
                    if (!chosen.active()) {
                        chosen = docker;
                    }
                    try {
                        found.put(IsolationLevel.GVISOR, DockerSandbox.start(dataDir, "gvisor"));
                    } catch (RuntimeException e) {
                        log.debug("gVisor sandbox isn't usable here: {}", e.getMessage());
                    }
                    try {
                        found.put(IsolationLevel.MICROVM, DockerSandbox.start(dataDir, "microvm"));
                    } catch (RuntimeException e) {
                        log.debug("microVM sandbox isn't usable here: {}", e.getMessage());
                    }
                } catch (RuntimeException e) {
                    log.debug("Docker sandbox isn't usable here: {}", e.getMessage());
                }
                found.put(IsolationLevel.NONE, OFF);
                if (!chosen.active()) {
                    log.warn("No sandbox driver is available on this machine (no bubblewrap, no Docker): confined "
                            + "Agent runs are refused. Install bubblewrap, or start with --sandbox docker; for "
                            + "local development, start explicitly with sandbox off.");
                }
            }
        }
        drivers = Map.copyOf(found);
        current = chosen;
        unconfinedAllowed = allowUnconfined;
        if (chosen.active()) {
            log.info("Agent runs are sandboxed with {} by default (can run: {}): each sees only its workspace and its "
                    + "company's CLI state", chosen.isolation(), String.join(", ", supported()));
        }
        return chosen;
    }
}
