package com.superagent.core.task;

/** A coding task's delivery: waiting for a person to merge or reject it, or one of those outcomes. */
public enum MergeState {
    NONE,
    PENDING,
    MERGED,
    REJECTED
}
