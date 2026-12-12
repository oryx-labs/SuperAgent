package com.superagent.event;

import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * Pulling stored messages for processing: oldest first, from a (receivedAt, id) cursor. A wake event only says
 * "something arrived"; the cursor is what makes delivery correct, so a missed wake-up loses nothing.
 */
@Service
public class InboxDeliveryService {

    public record Page(List<InboxEvent> items, String nextCursor) {
    }

    private final InboxEventStore events;

    public InboxDeliveryService(InboxEventStore events) {
        this.events = events;
    }

    public Page pending(String owner, String cursor, int limit) {
        Cursor from = Cursor.parse(cursor);
        return page(events.deliverable(owner, from.at(), from.id(), size(limit)), cursor);
    }

    /** A project's messages, same cursor contract; the project's own agent consumes these. */
    public Page pendingProject(String projectId, String cursor, int limit) {
        Cursor from = Cursor.parse(cursor);
        return page(events.deliverableProject(projectId, from.at(), from.id(), size(limit)), cursor);
    }

    private static Page page(List<InboxEvent> items, String cursor) {
        InboxEvent last = items.isEmpty() ? null : items.get(items.size() - 1);
        return new Page(items, last == null ? cursor : last.receivedAt().toEpochMilli() + ":" + last.id());
    }

    private static int size(int limit) {
        return Math.max(1, Math.min(limit, 200));
    }

    private record Cursor(Instant at, String id) {
        static Cursor parse(String cursor) {
            if (cursor == null || cursor.isBlank()) {
                return new Cursor(Instant.EPOCH, "");
            }
            int split = cursor.lastIndexOf(':');
            if (split <= 0 || split == cursor.length() - 1) {
                throw new IllegalArgumentException("游标格式不对");
            }
            try {
                return new Cursor(Instant.ofEpochMilli(Long.parseLong(cursor.substring(0, split))),
                        cursor.substring(split + 1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("游标格式不对");
            }
        }
    }
}
