package com.superagent.core.task;

/** Where a human task stands on the person's side; the task's own status stays PENDING until they finish. */
public enum HumanTaskState {
    ASSIGNED,
    ACCEPTED,
    BLOCKED,
    DONE,
    REJECTED
}
