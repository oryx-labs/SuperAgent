package com.superagent.core.inbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface InboxEventStore {

    /** Stores the event unless one with the same source + externalId exists; true when it was new. */
    boolean insertIfAbsent(InboxEvent event);

    void update(InboxEvent event);

    /** The owner's unprocessed events of this priority, oldest first. */
    List<InboxEvent> pending(String owner, EventPriority priority, int limit);

    /** The owner's most recent events, newest first. */
    List<InboxEvent> recent(String owner, int limit);

    /** A project's most recent events, newest first: what the project's own daily summary reads. */
    default List<InboxEvent> recentForProject(String projectId, int limit) {
        return List.of();
    }

    /** The owner's events after a (receivedAt, id) cursor, oldest first: what a processor pulls to take over. */
    List<InboxEvent> deliverable(String owner, Instant after, String afterId, int limit);

    /** A project's events after a (receivedAt, id) cursor, oldest first. */
    List<InboxEvent> deliverableProject(String projectId, Instant after, String afterId, int limit);

    /** Messages received in [from, to), for the audited compliance export; {@code owner} limits it to one person. */
    List<InboxEvent> export(Instant from, Instant to, String owner, int limit);

    Optional<InboxEvent> findEvent(String id);

    /** Every stored copy of one external message (one per recipient), for a recall or an edit to be applied. */
    List<InboxEvent> findByExternal(String source, String externalId);

    /** Drops events received before {@code cutoff}; returns how many. */
    int deleteBefore(Instant cutoff);
}
