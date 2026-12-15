package com.superagent.core.advancement;

/**
 * One moment a work item waits on its owner, as the module that owns the item sees it. The advancement loop takes
 * the lease, keeps the record and applies the limits; the module knows what the item is and how to nudge its owner.
 * {@code waitKey} identifies this particular wait (a day, a due state): the same key is nudged once, a new one is a
 * new thing to look at.
 */
public record AdvanceCandidate(
        WorkItemType type,
        String refId,
        String owner,
        String projectId,
        String title,
        WaitKind kind,
        String waitKey,
        String reason) {
}
