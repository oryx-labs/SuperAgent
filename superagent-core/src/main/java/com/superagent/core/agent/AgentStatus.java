package com.superagent.core.agent;

/** Lifecycle state of an {@link Agent}. DELETED is a soft delete: the row stays, the UI hides it. */
public enum AgentStatus {
    ACTIVE,
    /** Stopped by an administrator (security): new chats and tasks are refused, running ones ended. */
    SUSPENDED,
    DELETED
}
