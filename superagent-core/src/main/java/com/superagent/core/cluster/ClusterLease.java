package com.superagent.core.cluster;

import java.time.Instant;

/**
 * Who holds one cluster-wide single job ({@code job:task-scheduler}, {@code im:feishu:<company>} …): the holder
 * renews a short lease while alive; {@code version} is the fencing token, bumped every time it changes hands.
 */
public record ClusterLease(String leaseKey, String owner, long version, Instant expiresAt, Instant updatedAt) {
}
