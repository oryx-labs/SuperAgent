package com.superagent.core.inbox;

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
}
