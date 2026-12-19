package com.superagent.storage.jdbc;

import com.superagent.core.chat.LiveEventRow;
import com.superagent.core.chat.LiveTurnRow;
import com.superagent.core.chat.LiveTurnStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Live turns and their events round-trip on PostgreSQL, scoped to their company. */
@ExtendWith(InCompany.class)
class LiveTurnStoreTest {

    @Test
    void aTurnRunsIsFollowedAndEnds() {
        JdbcTemplate jdbc = PgTestDb.fresh("live-turns");
        PgLiveTurnStore store = new PgLiveTurnStore(jdbc);
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        String s1 = UUID.randomUUID().toString();
        String s2 = UUID.randomUUID().toString();

        store.start(new LiveTurnRow(s1, "", "node-a", "alice", "Alice", LiveTurnRow.RUNNING, "", null, t0, t0));
        store.start(new LiveTurnRow(s2, "", "node-a", "bob", "Bob", LiveTurnRow.RUNNING, "", null, t0, t0));

        store.append(s1, List.of(new LiveEventRow(1, "text", "你")), "你", null, t0.plusSeconds(1));
        store.append(s1, List.of(new LiveEventRow(2, "tool_use", "Read"), new LiveEventRow(3, "text", "好")), "你好",
                "Read", t0.plusSeconds(2));

        assertThat(store.find(s1)).get().satisfies(r -> {
            assertThat(r.ownerNode()).isEqualTo("node-a");
            assertThat(r.userId()).isEqualTo("alice");
            assertThat(r.byName()).isEqualTo("Alice");
            assertThat(r.text()).isEqualTo("你好");
            assertThat(r.activity()).isEqualTo("Read");
            assertThat(r.running()).isTrue();
        });
        assertThat(store.eventsAfter(s1, 0)).extracting(LiveEventRow::type, LiveEventRow::payload)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("text", "你"),
                        org.assertj.core.groups.Tuple.tuple("tool_use", "Read"),
                        org.assertj.core.groups.Tuple.tuple("text", "好"));
        assertThat(store.eventsAfter(s1, 2)).extracting(LiveEventRow::type).containsExactly("text");

        // Fresh running turns are visible; one that stopped being updated is not.
        assertThat(store.running(t0.plusSeconds(5))).extracting(LiveTurnRow::sessionId)
                .containsExactlyInAnyOrder(s1, s2);
        assertThat(store.runningBySession(s1, t0.plusSeconds(5))).isPresent();
        assertThat(store.running(t0.plusSeconds(5).plus(LiveTurnStore.STALE))).isEmpty();
        assertThat(store.runningBySession(s1, t0.plusSeconds(5).plus(LiveTurnStore.STALE))).isEmpty();

        store.finish(s1, LiveTurnRow.DONE, t0.plusSeconds(3));
        assertThat(store.running(t0.plusSeconds(5))).extracting(LiveTurnRow::sessionId).containsExactly(s2);
        assertThat(store.find(s1)).get().satisfies(r -> assertThat(r.running()).isFalse());
        // A finished turn's events are still there for a reconnect to replay.
        assertThat(store.eventsAfter(s1, 0)).hasSize(3);

        // Another company sees nothing of it.
        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.find(s1)).isEmpty();
            assertThat(store.running(Instant.now())).isEmpty();
            assertThat(store.eventsAfter(s1, 0)).isEmpty();
        });

        // Cleanup drops turns last updated before the cutoff and leaves the rest alone.
        store.start(new LiveTurnRow(s2, "", "node-b", "bob", "Bob", LiveTurnRow.RUNNING, "", null,
                t0.plusSeconds(60), t0.plusSeconds(60)));
        store.append(s2, List.of(new LiveEventRow(1, "text", "hi")), "hi", null, t0.plusSeconds(60));
        store.cleanup(t0.plusSeconds(30));
        assertThat(store.find(s1)).isEmpty();
        assertThat(store.eventsAfter(s1, 0)).isEmpty();
        assertThat(store.find(s2)).isPresent();
        assertThat(store.eventsAfter(s2, 0)).hasSize(1);
    }
}
