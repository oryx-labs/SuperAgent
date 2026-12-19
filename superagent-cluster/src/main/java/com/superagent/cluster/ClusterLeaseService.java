package com.superagent.cluster;

import com.superagent.core.cluster.ClusterLeaseStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Cluster-wide single jobs in PostgreSQL: the node that holds a lease runs the job and renews it while alive; another
 * node takes over after it expires. The fencing version lets a stale holder notice it lost the lease.
 */
@Service
public class ClusterLeaseService {

    private final ClusterLeaseStore store;
    private final String owner;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    public ClusterLeaseService(ClusterLeaseStore store,
                               @Value("${superagent.node.id:}") String nodeId,
                               @Value("${superagent.cluster.lease-ttl-ms:30000}") long ttlMs) {
        this(store, nodeId == null || nodeId.isBlank() ? ClusterNodeService.defaultNodeId() : nodeId.strip(),
                Duration.ofMillis(Math.max(3000, ttlMs)), Clock.systemUTC());
    }

    /** Tests: explicit owner and clock. */
    ClusterLeaseService(ClusterLeaseStore store, String owner, Duration ttl, Clock clock) {
        this.store = store;
        this.owner = owner;
        this.ttl = ttl;
        this.clock = clock;
    }

    /** The fencing version this node now holds (&gt; 0), or 0 when another node holds the lease. */
    public long acquire(String leaseKey) {
        return acquire(leaseKey, ttl);
    }

    /** As above, with a lease lasting {@code ttl} (for a sweep that can take longer than the default). */
    public long acquire(String leaseKey, Duration ttl) {
        Instant now = clock.instant();
        return store.acquire(leaseKey, owner, now, now.plus(ttl));
    }

    public boolean renew(String leaseKey, long version) {
        return renew(leaseKey, version, ttl);
    }

    public boolean renew(String leaseKey, long version, Duration ttl) {
        Instant now = clock.instant();
        return store.renew(leaseKey, owner, version, now, now.plus(ttl));
    }

    public boolean release(String leaseKey, long version) {
        return store.release(leaseKey, owner, version, clock.instant());
    }

    /** Whether this node still holds exactly {@code version} and the lease has not expired. */
    public boolean owns(String leaseKey, long version) {
        return store.owns(leaseKey, owner, version, clock.instant());
    }

    public Duration ttl() {
        return ttl;
    }

    public String owner() {
        return owner;
    }
}
