package com.superagent.core.sandbox;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Drives persistent sandboxes on a Worker (docs/superagent-runtime-isolation.html §16): one per employee or project,
 * a long-lived container with persistent volumes. Only strong isolation levels (docker, gvisor, microvm) have one.
 */
public interface SandboxDriver {

    /**
     * What to act on: {@code sandbox} the record's id (also the container name), {@code key} the relative directory
     * its volumes live under ({@code <company>/<employee>} and the like), {@code isolation} its level, and its limits.
     */
    record Spec(String sandbox, String key, String isolation, double cpus, int memoryMb, int diskGb) {
    }

    /**
     * A persistent sandbox on this Worker: its container, where its work and home volumes are, its status
     * ({@link Sandbox#STATUS_STOPPED} or {@link Sandbox#STATUS_RUNNING}), and while running its load.
     */
    record Info(String sandbox, String container, String volume, String home, String status, Double cpuPercent,
                Long memoryUsedMb, Long diskUsedMb) {
    }

    /** What a command run inside a sandbox gave. */
    record Exec(Integer exitCode, String stdout, String stderr) {
    }

    /** The isolation level this driver runs: {@code docker}, {@code gvisor} or {@code microvm}. */
    String isolation();

    /** Makes its volumes and container if missing; not started. */
    Info ensure(Spec spec) throws IOException;

    /** Ensures it and starts it if not running. */
    Info start(Spec spec) throws IOException;

    /** Stops its container; its volumes stay. */
    Info stop(Spec spec) throws IOException;

    /** Removes its container and its volumes. */
    void remove(Spec spec) throws IOException;

    /** Runs {@code argv} in the running sandbox; {@code workdir} is inside its work or home volume. */
    Exec exec(Spec spec, List<String> argv, String workdir, Map<String, String> env, Long timeoutMillis)
            throws IOException;

    /** The persistent sandboxes this Worker still has (after a restart): reconciles with the control plane's records. */
    List<Info> adopt() throws IOException;

    /** Its status and load now. */
    Info stats(Spec spec) throws IOException;

    /**
     * Rewrites {@code pb} to run inside the persistent sandbox {@code container} (docker exec), with the environment
     * it already has; returns what to end when the process is killed. Its working directory and writable paths are
     * inside the sandbox's volumes already. {@code maxRuns}: how many runs may execute in it at once (null: no limit).
     */
    Runnable confine(ProcessBuilder pb, String container, Integer maxRuns);
}
