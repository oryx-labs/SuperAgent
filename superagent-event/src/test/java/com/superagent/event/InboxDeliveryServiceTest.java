package com.superagent.event;

import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Pulling by cursor: oldest first, a page at a time; a cursor that can't be parsed is refused. */
class InboxDeliveryServiceTest {

    private final Map<String, InboxEvent> rows = new LinkedHashMap<>();

    private final InboxEventStore store = new InboxEventStore() {
        @Override public boolean insertIfAbsent(InboxEvent e) { return rows.putIfAbsent(e.id(), e) == null; }
        @Override public void update(InboxEvent e) { rows.put(e.id(), e); }
        @Override public List<InboxEvent> pending(String owner, EventPriority p, int limit) { return List.of(); }
        @Override public List<InboxEvent> recent(String owner, int limit) { return List.copyOf(rows.values()); }
        @Override public List<InboxEvent> deliverable(String owner, Instant after, String afterId, int limit) {
            return rows.values().stream()
                    .filter(e -> e.owner().equals(owner) && e.projectId() == null)
                    .filter(e -> e.receivedAt().isAfter(after)
                            || (e.receivedAt().equals(after) && e.id().compareTo(afterId) > 0))
                    .sorted(Comparator.comparing(InboxEvent::receivedAt).thenComparing(InboxEvent::id))
                    .limit(limit).toList();
        }
        @Override public List<InboxEvent> deliverableProject(String projectId, Instant after, String afterId, int limit) {
            return rows.values().stream()
                    .filter(e -> projectId.equals(e.projectId()))
                    .filter(e -> e.receivedAt().isAfter(after)
                            || (e.receivedAt().equals(after) && e.id().compareTo(afterId) > 0))
                    .sorted(Comparator.comparing(InboxEvent::receivedAt).thenComparing(InboxEvent::id))
                    .limit(limit).toList();
        }
        @Override public List<InboxEvent> export(Instant from, Instant to, String owner, int limit) {
            return List.of();
        }
        @Override public Optional<InboxEvent> findEvent(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public List<InboxEvent> findByExternal(String source, String externalId) {
            return rows.values().stream()
                    .filter(e -> e.source().equals(source) && e.externalId().equals(externalId))
                    .toList();
        }
        @Override public int deleteBefore(Instant cutoff) { return 0; }
    };

    private final InboxDeliveryService delivery = new InboxDeliveryService(store);

    private void arrives(String id, long millis) {
        Instant at = Instant.ofEpochMilli(millis);
        rows.put(id, new InboxEvent(id, "ada", "feishu", id, "c", "群", "group", null, "s", "s", "t",
                false, null, EventPriority.P2, null, false, null, at, at, at));
    }

    @Test
    void pagesOldestFirstAndContinuesFromTheCursor() {
        arrives("m1", 1_000);
        arrives("m2", 2_000);
        arrives("m3", 3_000);

        InboxDeliveryService.Page first = delivery.pending("ada", null, 2);
        assertThat(first.items()).extracting(InboxEvent::id).containsExactly("m1", "m2");
        assertThat(first.nextCursor()).isEqualTo("2000:m2");

        InboxDeliveryService.Page second = delivery.pending("ada", first.nextCursor(), 2);
        assertThat(second.items()).extracting(InboxEvent::id).containsExactly("m3");
        assertThat(second.nextCursor()).isEqualTo("3000:m3");

        InboxDeliveryService.Page empty = delivery.pending("ada", second.nextCursor(), 2);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.nextCursor()).isEqualTo(second.nextCursor());
    }

    @Test
    void aBrokenCursorIsRefused() {
        assertThatThrownBy(() -> delivery.pending("ada", "not-a-cursor", 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void projectMessagesArePulledSeparately() {
        arrives("m1", 1_000);
        Instant at = Instant.ofEpochMilli(2_000);
        rows.put("p1", new InboxEvent("p1", "u1", "feishu", "p1", "c", "群", "group", null, "s", "s", "t",
                false, null, EventPriority.P2, null, false, null, at, at, at,
                "text", "p1", "user", null, null, null, null, "proj-1"));

        assertThat(delivery.pending("ada", null, 10).items())
                .extracting(InboxEvent::id).containsExactly("m1");
        assertThat(delivery.pendingProject("proj-1", null, 10).items())
                .extracting(InboxEvent::id).containsExactly("p1");
    }
}
