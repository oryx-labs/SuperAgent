package com.superagent.core.inbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The clusters a company is working on, by person or by project. */
public interface EventClusterStore {

    Optional<EventCluster> find(String clusterKey);

    Optional<EventCluster> findById(String id);

    EventCluster save(EventCluster cluster);

    /** A person's clusters, most recently active first. */
    List<EventCluster> byOwner(String owner, int limit);

    /** A project's clusters, most recently active first. */
    List<EventCluster> byProject(String projectId, int limit);

    /** Clusters whose last activity is before {@code cutoff}, oldest first: what retention may remove. */
    default List<EventCluster> oldBefore(Instant cutoff, int limit) {
        return List.of();
    }

    /** A person's clusters explicitly waiting for them, last active before {@code cutoff}, oldest first. */
    default List<EventCluster> waitingHumanBefore(Instant cutoff, int limit) {
        return List.of();
    }

    /** Removes one cluster row; false when it was already gone. */
    default boolean delete(String id) {
        return false;
    }
}
