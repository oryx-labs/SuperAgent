package com.superagent.core.advancement;

import java.util.List;

/**
 * One kind of work item the advancement loop can move on, implemented by the module that owns it (to-dos and event
 * clusters in the event module, requirements in the requirement module). The loop takes the lease, keeps the record
 * and applies the limits; the module reads its own items and nudges its owner, which is all this first version asks
 * of them — creating tasks or changing scope stays with the person.
 */
public interface WorkItemAdvancer {

    WorkItemType type();

    /** Items of this kind that wait on their owner now, at most a page. Runs inside the company's tenant context. */
    List<AdvanceCandidate> waiting();

    /**
     * The low-risk action: nudge the owner about this item (a notice on their to-do page). False when there was
     * nothing to send any more — the item moved on between reading it and acting, so nothing is recorded.
     */
    boolean remind(AdvanceCandidate item, String reason);
}
