package com.superagent.runtime.sandbox;

import com.superagent.core.sandbox.SandboxDriver;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What confines a process run on a user's behalf (an agent CLI, a coding task's build) to its {@link RunView}. A Worker
 * has one, chosen with {@code --sandbox}: bubblewrap, Docker, or none ({@link RunSandbox}).
 */
public interface Sandbox {

    String NONE = "none";

    /** What the Worker reports as its isolation: {@code none}, {@code bwrap}, {@code docker}, {@code gvisor} or {@code microvm}. */
    String isolation();

    default boolean active() {
        return !NONE.equals(isolation());
    }

    /**
     * Rewrites {@code pb} to run inside, in {@code workdir}, with {@code writable} (the admin's code directories) bound
     * writable too (call it last, after the environment and the resolved command are set). Returns what else to end
     * when the process is killed: killing a Docker client leaves its container running.
     */
    Runnable confine(ProcessBuilder pb, Path workdir, List<String> writable);

    /**
     * What a run reaches besides its files (12-06 §6.3): the Worker's egress proxy, and the Worker's own loopback
     * ports (model gateway, file MCP, the proxy itself).
     */
    record Egress(String proxy, Set<Integer> ports) {
        public Egress {
            ports = Set.copyOf(ports);
        }
    }

    /** Drives persistent sandboxes at this level; null at levels without them (none, bwrap). */
    default SandboxDriver persistent() {
        return null;
    }

    /** Told once, when the Worker's own services are up, before any run. */
    default void egress(Egress egress) {
    }

    /**
     * A security domain's own way out (company + delegate + authorization scope): its own proxy address and ports,
     * reached over its own bridge socket, so a run of this domain never sees another domain's socket or policy. A run
     * whose domain has none registered uses the Worker's {@link #egress(Egress) default}.
     */
    default void domainEgress(String domain, Egress egress) {
    }

    /** A scope naming the run whose process is being confined; closed to end it. */
    public interface RunScope extends AutoCloseable {
        @Override
        void close();
    }

    final class RunHolder {
        static final ThreadLocal<String> RUN = new ThreadLocal<>();
        static final ThreadLocal<String> DOMAIN = new ThreadLocal<>();

        private RunHolder() {
        }
    }

    /** While a run of {@code domain} is being confined: the sandbox picks that domain's own egress. Null: default. */
    public static RunScope withDomain(String domain) {
        String before = RunHolder.DOMAIN.get();
        if (domain != null && !domain.isBlank()) {
            RunHolder.DOMAIN.set(domain);
        }
        return () -> {
            if (before == null) {
                RunHolder.DOMAIN.remove();
            } else {
                RunHolder.DOMAIN.set(before);
            }
        };
    }

    /** The security domain of the run being confined on this thread, or null. */
    public static String domain() {
        return RunHolder.DOMAIN.get();
    }

    /**
     * While a process for {@code run} is being confined, the proxy URL carries the run id as its user, so a refusal
     * reported by the egress proxy can say which run it was for. Null / blank: the plain URL.
     */
    public static RunScope withRun(String run) {
        String before = RunHolder.RUN.get();
        if (run != null && !run.isBlank() && run.matches("[A-Za-z0-9._-]{1,128}")) {
            RunHolder.RUN.set(run);
        }
        return () -> {
            if (before == null) {
                RunHolder.RUN.remove();
            } else {
                RunHolder.RUN.set(before);
            }
        };
    }

    /** Points a run's tools at the proxy; loopback (the Worker's own services) stays direct. */
    static void proxyEnv(Map<String, String> env, Egress egress) {
        String proxy = egress.proxy();
        String run = RunHolder.RUN.get();
        if (run != null) {
            int scheme = proxy.indexOf("://");
            if (scheme > 0) {
                proxy = proxy.substring(0, scheme + 3) + run + "@" + proxy.substring(scheme + 3);
            }
        }
        for (String k : List.of("HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy")) {
            env.put(k, proxy);
        }
        env.put("NO_PROXY", "127.0.0.1,localhost,::1");
        env.put("no_proxy", "127.0.0.1,localhost,::1");
    }
}
