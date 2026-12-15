package com.superagent.core.notify;

import java.util.List;

/** Where notification attempts are kept: one row per channel per notice, updated as it is sent or fails. */
public interface NotificationLogStore {

    void save(NotificationLog entry);

    /** One attempt by id, to settle its status once the queue knows how the send went. */
    java.util.Optional<NotificationLog> find(String id);

    /** The owner's latest attempts, newest first. */
    List<NotificationLog> recent(String owner, int limit);

    /** Drops attempts older than {@code cutoff}; returns how many. */
    default int deleteBefore(java.time.Instant cutoff) {
        return 0;
    }
}
