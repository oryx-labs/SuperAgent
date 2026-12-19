package com.superagent.cluster;

import java.time.Duration;

/**
 * Helpers for jobs calling {@link ClusterJobService}: when there is no cluster (unit tests), the work just runs on
 * this node as before.
 */
public final class ClusterJobs {

    /**
     * The lease whose holder admits, runs and watches tasks (their session pool and running turns are in its memory);
     * task requests that reach another router are forwarded to it.
     */
    public static final String TASK_SCHEDULER = "job:task-scheduler";

    private ClusterJobs() {
    }

    /** Runs {@code work} only on the node that holds {@code leaseKey}; whether it ran here. */
    public static boolean run(ClusterJobService cluster, String leaseKey, Runnable work) {
        if (cluster == null) {
            work.run();
            return true;
        }
        return cluster.runIfHeld(leaseKey, work);
    }

    /** As above, the holder keeping the lease for {@code holdFor} between its ticks. */
    public static boolean run(ClusterJobService cluster, String leaseKey, Duration holdFor, Runnable work) {
        if (cluster == null) {
            work.run();
            return true;
        }
        return cluster.runIfHeld(leaseKey, holdFor, work);
    }
}
