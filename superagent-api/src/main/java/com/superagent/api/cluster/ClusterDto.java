package com.superagent.api.cluster;

import java.time.Instant;
import java.util.List;

/**
 * The cluster as this router sees it (docs/prd/superagent-cluster.html §12): its own place and every node that
 * registered. Admin-only.
 */
public record ClusterDto(String nodeId, String role, String address, boolean draining, List<Node> nodes) {

    /** One node; {@code online} = its heartbeat is within the timeout, {@code current} = this router. */
    public record Node(String nodeId, String roles, String address, String version, Instant startedAt,
                       Instant lastSeenAt, boolean online, boolean current, boolean draining) {
    }
}
