package com.superagent.core.cluster;

import java.time.Instant;

/**
 * One OryxWork node of a deployment: a router (the control plane), a worker (execution), or both. Platform-wide:
 * not scoped by {@link com.superagent.core.tenant.TenantContext}.
 *
 * @param roles canonical, comma separated: {@code router}, {@code worker} or {@code router,worker}
 * @param draining the router takes no new work (new turns refused, cluster jobs skipped so its leases run out)
 */
public record ClusterNode(String nodeId, String roles, String address, String version, Instant startedAt,
                          Instant lastSeenAt, boolean draining) {

    public static final String ROUTER = "router";
    public static final String WORKER = "worker";
    /** Roles of a node that does both, as stored and reported. */
    public static final String BOTH = ROUTER + "," + WORKER;

    public boolean hasRole(String role) {
        for (String r : roles == null ? new String[0] : roles.split(",")) {
            if (r.strip().equalsIgnoreCase(role)) {
                return true;
            }
        }
        return false;
    }

    public boolean router() {
        return hasRole(ROUTER);
    }

    public boolean worker() {
        return hasRole(WORKER);
    }
}
