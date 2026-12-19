package com.superagent.core.cluster;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistence SPI for cluster-wide leases. Platform-wide: not scoped by a company. */
public interface ClusterLeaseStore {

    /**
     * Takes or keeps the lease for {@code owner}: succeeds when it is free, expired, or already the owner's. Returns
     * the new fencing version (&gt; 0), or 0 when another node holds it.
     */
    long acquire(String leaseKey, String owner, Instant now, Instant expiresAt);

    /** Extends the lease only while {@code owner} still holds exactly {@code version} and it has not expired. */
    boolean renew(String leaseKey, String owner, long version, Instant now, Instant expiresAt);

    /** Gives the lease up now (it becomes free for the next acquirer; the version is kept, so it never repeats). */
    boolean release(String leaseKey, String owner, long version, Instant now);

    /** True while {@code owner} holds exactly {@code version} and it has not expired (expiry is exclusive). */
    boolean owns(String leaseKey, String owner, long version, Instant now);

    Optional<ClusterLease> find(String leaseKey);

    List<ClusterLease> list();
}
