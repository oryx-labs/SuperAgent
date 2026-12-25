package com.superagent.storage.jdbc;

import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySummary;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** Facts, summaries and the audit of one memory model, for every scope, on PostgreSQL. */
@ExtendWith(InCompany.class)
class MemoryStoreTest {

    private static MemoryFact fact(String id, MemoryScope scope, String scopeId, String category, String text,
                                   MemoryFact.Status status, double confidence, boolean pinned, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, status, "chat:s1", confidence, pinned, "alice", null,
                at, at, null, 0);
    }

    @Test
    void factsAreScopedSearchedAndSummarisedPerScope() {
        JdbcTemplate jdbc = PgTestDb.fresh("memory");
        PgMemoryFactStore facts = new PgMemoryFactStore(jdbc);
        PgMemorySummaryStore summaries = new PgMemorySummaryStore(jdbc);
        PgMemoryEventStore events = new PgMemoryEventStore(jdbc);
        Instant now = Instant.now();
        facts.save(fact("f1", MemoryScope.AGENT, "a1", "用户偏好", "回答用中文，不要客套", MemoryFact.Status.ACTIVE,
                1.0, true, now));
        facts.save(fact("f2", MemoryScope.AGENT, "a1", "项目理解", "看板项目给 A 客户", MemoryFact.Status.ACTIVE,
                0.7, false, now.plusSeconds(1)));
        facts.save(fact("f3", MemoryScope.AGENT, "a1", "项目理解", "已经过时的一条", MemoryFact.Status.DELETED,
                0.7, false, now.plusSeconds(2)).withDeleted("alice", "user deleted", now.plusSeconds(2)));
        facts.save(fact("p1", MemoryScope.PROJECT, "p1", "工作约定", "金额保留两位", MemoryFact.Status.ACTIVE, 1.0,
                true, now));
        facts.save(fact("t1", MemoryScope.TASK, "t1", "进行中与待办", "等接口联调", MemoryFact.Status.ACTIVE, 0.7,
                false, now));

        assertThat(facts.list(MemoryScope.AGENT, "a1", true)).extracting(MemoryFact::id)
                .containsExactly("f2", "f1"); // newest first; the soft-deleted one is left out
        assertThat(facts.list(MemoryScope.AGENT, "a1", false)).hasSize(2); // soft-deleted rows never show by default
        assertThat(facts.countActive(MemoryScope.AGENT, "a1")).isEqualTo(2);

        assertThat(facts.search(MemoryScope.AGENT, "a1", "回答", 10)).extracting(MemoryFact::id).containsExactly("f1");
        assertThat(facts.search(MemoryScope.AGENT, "a1", "看板 项目", 10)).extracting(MemoryFact::id)
                .containsExactly("f2"); // every word
        assertThat(facts.search(MemoryScope.AGENT, "a1", "看板 回答", 10)).extracting(MemoryFact::id)
                .containsExactlyInAnyOrder("f1", "f2"); // any word, when no one fact has them all
        assertThat(facts.search(MemoryScope.AGENT, "a2", "回答", 10)).isEmpty(); // another scope's facts are not here

        summaries.save(new MemorySummary(MemoryScope.AGENT, "a1", "# Ada 的记忆\n\n## 用户偏好\n- 回答用中文", now));
        assertThat(summaries.find(MemoryScope.AGENT, "a1")).get().extracting(MemorySummary::text)
                .isEqualTo("# Ada 的记忆\n\n## 用户偏好\n- 回答用中文");
        summaries.softDelete(MemoryScope.AGENT, "a1", "alice", "manual", now.plusSeconds(3));
        assertThat(summaries.find(MemoryScope.AGENT, "a1")).isEmpty();
        // The row stays in place with its delete mark.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM memory_summary WHERE scope = 'AGENT'"
                + " AND scope_id = 'a1' AND deleted_at IS NOT NULL AND deleted_by = 'alice'"
                + " AND delete_reason = 'manual'", Integer.class)).isEqualTo(1);
        summaries.save(new MemorySummary(MemoryScope.AGENT, "a1", "# Ada 的记忆\n\n## 用户偏好\n- 回答用中文", now));
        assertThat(summaries.find(MemoryScope.AGENT, "a1")).isPresent(); // saving again clears the mark

        events.append(new MemoryEvent("e1", MemoryScope.AGENT, "a1", "f1", MemoryEvent.Action.ADD, null, "回答用中文",
                "alice", null, now));
        assertThat(events.recent(MemoryScope.AGENT, "a1", 10)).singleElement().satisfies(e -> {
            assertThat(e.action()).isEqualTo(MemoryEvent.Action.ADD);
            assertThat(e.afterText()).isEqualTo("回答用中文");
        });

        // Use counts and the cross-scope listing the cleanup and the insights read.
        facts.used("f2", now);
        assertThat(facts.find("f2")).get().satisfies(f -> {
            assertThat(f.useCount()).isEqualTo(1);
            assertThat(f.lastUsedAt()).isNotNull();
        });
        assertThat(facts.listAll(MemoryScope.AGENT, 100)).extracting(MemoryFact::id)
                .containsExactlyInAnyOrder("f1", "f2"); // every agent's active facts, not just one scope id
        assertThat(facts.listAll(MemoryScope.PROJECT, 100)).extracting(MemoryFact::id).containsExactly("p1");

        // Superseded / deleted facts past their retention are what cleanup marks deleted; fresh ones stay.
        facts.save(fact("f4", MemoryScope.AGENT, "a1", "其他", "旧的一条", MemoryFact.Status.SUPERSEDED, 0.7, false,
                now.minusSeconds(86_400L * 120)));
        assertThat(facts.inactiveBefore(now.minusSeconds(86_400L * 90), 10)).extracting(MemoryFact::id)
                .containsExactly("f4"); // f3 was already soft-deleted

        facts.softDelete("f4", "system", "inactive retention expired", now);
        assertThat(facts.find("f4")).isEmpty();
        assertThat(facts.inactiveBefore(now.minusSeconds(86_400L * 90), 10)).isEmpty();
        assertThat(facts.listIncludingDeleted(MemoryScope.AGENT, "a1")).filteredOn(f -> f.id().equals("f4"))
                .singleElement().satisfies(f -> {
                    assertThat(f.status()).isEqualTo(MemoryFact.Status.SUPERSEDED); // status is left as it was
                    assertThat(f.deletedAt()).isNotNull();
                    assertThat(f.deletedBy()).isEqualTo("system");
                    assertThat(f.deleteReason()).isEqualTo("inactive retention expired");
                });

        facts.softDelete("f1", "alice", "manual", now.plusSeconds(5));
        facts.softDelete("f1", "bob", "again", now.plusSeconds(6)); // a second delete leaves the first mark
        assertThat(facts.find("f1")).isEmpty();
        assertThat(facts.list(MemoryScope.AGENT, "a1", false)).extracting(MemoryFact::id).containsExactly("f2");
        assertThat(facts.countActive(MemoryScope.AGENT, "a1")).isEqualTo(1);
        assertThat(facts.search(MemoryScope.AGENT, "a1", "回答", 10)).isEmpty();
        assertThat(facts.listAll(MemoryScope.AGENT, 100)).extracting(MemoryFact::id).containsExactly("f2");
        assertThat(facts.listIncludingDeleted(MemoryScope.AGENT, "a1")).extracting(MemoryFact::id)
                .containsExactlyInAnyOrder("f1", "f2", "f3", "f4");
        assertThat(facts.listIncludingDeleted(MemoryScope.AGENT, "a1")).filteredOn(f -> f.id().equals("f1"))
                .singleElement().satisfies(f -> {
                    assertThat(f.status()).isEqualTo(MemoryFact.Status.ACTIVE);
                    assertThat(f.deletedBy()).isEqualTo("alice");
                    assertThat(f.deleteReason()).isEqualTo("manual");
                    assertThat(f.deletedAt()).isNotNull();
                });
        facts.used("f1", now);
        assertThat(facts.listIncludingDeleted(MemoryScope.AGENT, "a1")).filteredOn(f -> f.id().equals("f1"))
                .singleElement().satisfies(f -> {
                    assertThat(f.useCount()).isZero(); // a soft-deleted fact is no longer counted as used
                    assertThat(f.lastUsedAt()).isNull();
                });

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(facts.list(MemoryScope.AGENT, "a1", false)).isEmpty();
            assertThat(facts.find("f2")).isEmpty();
            assertThat(facts.listIncludingDeleted(MemoryScope.AGENT, "a1")).isEmpty();
            facts.softDelete("f2", "other", "cross", now);
            summaries.softDelete(MemoryScope.AGENT, "a1", "other", "cross", now);
            assertThat(summaries.find(MemoryScope.AGENT, "a1")).isEmpty();
            assertThat(events.recent(MemoryScope.AGENT, "a1", 10)).isEmpty();
        });
        assertThat(facts.find("f2")).get().satisfies(f -> assertThat(f.deletedAt()).isNull());
        assertThat(summaries.find(MemoryScope.AGENT, "a1")).isPresent();
    }
}
