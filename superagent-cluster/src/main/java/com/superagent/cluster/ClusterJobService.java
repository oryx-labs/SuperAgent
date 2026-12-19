package com.superagent.cluster;

import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Cluster-wide single jobs, with a sticky holder: every node ticks as before, but a tick only runs on the node that
 * holds {@code leaseKey}. The holder re-takes it on each tick (extending it by {@code holdFor}, same fencing version),
 * so it keeps running the job every tick; the others skip until it stops ticking, and the first to ask after the lease
 * ran out takes over. {@code holdFor} is the failover delay: longer than the tick, short enough to take over soon.
 * No release on purpose: a node that dies mid-sweep is covered by the same expiry.
 */
@Service
public class ClusterJobService {

    private final ClusterLeaseService leases;
    private ClusterNodeService nodes; // null in tests: never draining

    public ClusterJobService(ClusterLeaseService leases) {
        this.leases = leases;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNodes(ClusterNodeService nodes) {
        this.nodes = nodes;
    }

    /** Runs {@code work} this round only on the node that gets {@code leaseKey}'s lease for {@code holdFor}. */
    public boolean runIfHeld(String leaseKey, Duration holdFor, Runnable work) {
        // A draining node stops taking jobs: its leases run out and another router takes them over.
        if (nodes != null && nodes.draining()) {
            return false;
        }
        if (leases.acquire(leaseKey, holdFor) == 0) {
            return false;
        }
        work.run();
        return true;
    }

    /** As above, holding for the configured default lease TTL. */
    public boolean runIfHeld(String leaseKey, Runnable work) {
        return runIfHeld(leaseKey, leases.ttl(), work);
    }
}
