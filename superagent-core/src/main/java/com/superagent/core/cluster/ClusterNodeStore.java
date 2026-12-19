package com.superagent.core.cluster;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistence SPI for the deployment's nodes. Platform-wide: not scoped by a company. */
public interface ClusterNodeStore {

    /** Inserts or replaces the node's row (a restarted node keeps its id and gets a new {@code startedAt}). */
    void save(ClusterNode node);

    void heartbeat(String nodeId, Instant at);

    void delete(String nodeId);

    Optional<ClusterNode> find(String nodeId);

    List<ClusterNode> list();
}
