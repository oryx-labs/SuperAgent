package com.superagent.core.inbox;

import java.util.List;

/** What a cluster is made of: its messages, and later the to-dos, requirements and tasks it became. */
public interface EventLinkStore {

    /** True when the link is new; a repeated link is a no-op. */
    boolean link(String clusterId, String linkType, String target);

    /** Drops a link; used when a person splits messages out of a cluster or merges two clusters. */
    boolean unlink(String clusterId, String linkType, String target);

    /** Targets of one kind, oldest first. */
    List<String> targets(String clusterId, String linkType);

    /**
     * The cluster a target of this kind points at, when it points to one (a conversation that merged into a cluster
     * remembers it here). Empty when none does.
     */
    default java.util.Optional<String> clusterOf(String linkType, String target) {
        return java.util.Optional.empty();
    }

    /** Drops everything linked to a cluster, when the cluster itself is removed by retention. */
    default int deleteByCluster(String clusterId) {
        return 0;
    }
}
