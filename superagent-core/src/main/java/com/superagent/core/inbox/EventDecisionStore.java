package com.superagent.core.inbox;

import java.util.List;

/** The judgements made about a cluster; append-only, so a decision can always be explained and replayed. */
public interface EventDecisionStore {

    void add(EventDecision decision);

    /** A cluster's decisions, oldest first. */
    List<EventDecision> byCluster(String clusterId, int limit);

    /** Drops a cluster's decisions, when the cluster itself is removed by retention. */
    default int deleteByCluster(String clusterId) {
        return 0;
    }
}
