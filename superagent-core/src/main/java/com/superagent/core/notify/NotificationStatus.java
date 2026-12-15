package com.superagent.core.notify;

/** An alert fires until the condition goes away; a notice has no state to resolve. */
public enum NotificationStatus {
    FIRING,
    RESOLVED
}
