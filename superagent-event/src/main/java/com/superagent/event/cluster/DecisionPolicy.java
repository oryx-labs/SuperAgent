package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.InboxEvent;
import java.util.Optional;

/**
 * One opinion on what a cluster should become — notify, record, to-do, task. Policies run in order; the first one
 * that speaks wins. A model-backed policy can be added without touching the pipeline.
 */
public interface DecisionPolicy {

    /** One decision: the action, how sure, and why. */
    record Decision(String action, double confidence, String reason, String by) {}

    /** Lower runs first; the built-in rules use 100. */
    default int order() {
        return 100;
    }

    Optional<Decision> decide(EventCluster cluster, InboxEvent event);
}
