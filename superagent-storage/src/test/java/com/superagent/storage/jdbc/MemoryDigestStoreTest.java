package com.superagent.storage.jdbc;

import com.superagent.core.memory.MemoryDigest;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The L1 digests: one per distilled batch, pending ones first, isolated per company. */
@ExtendWith(InCompany.class)
class MemoryDigestStoreTest {

    private static MemoryDigest digest(String id, MemoryScope scope, String scopeId, String text,
                                       MemoryDigest.Status status, Instant from, Instant to) {
        return new MemoryDigest(id, scope, scopeId, from, to, "m-" + id, "m-" + id, 2, text, status, from);
    }

    @Test
    void digestsAreListedNewestFirstAndPendingOnesOldestFirst() {
        JdbcTemplate jdbc = PgTestDb.fresh("memory-digest");
        PgMemoryDigestStore digests = new PgMemoryDigestStore(jdbc);
        Instant now = Instant.now();
        digests.save(digest("d1", MemoryScope.AGENT, "a1", "第一批：用户要中文回复", MemoryDigest.Status.PRODUCED,
                now, now.plusSeconds(60)));
        digests.save(digest("d2", MemoryScope.AGENT, "a1", "第二批：看板项目给 A 客户", MemoryDigest.Status.PENDING_MERGE,
                now.plusSeconds(60), now.plusSeconds(120)));
        MemoryDigest d3 = digest("d3", MemoryScope.AGENT, "a1", "第三批：金额保留两位", MemoryDigest.Status.PENDING_MERGE,
                now.plusSeconds(120), now.plusSeconds(180));
        digests.save(d3);
        digests.save(digest("x1", MemoryScope.AGENT, "a2", "另一个 Agent 的", MemoryDigest.Status.PRODUCED, now, now));
        digests.save(digest("c1", MemoryScope.COMPANY, "acme", "公司级的", MemoryDigest.Status.PRODUCED, now, now));

        assertThat(digests.list(MemoryScope.AGENT, "a1", 10)).extracting(MemoryDigest::id)
                .containsExactly("d3", "d2", "d1");
        assertThat(digests.list(MemoryScope.AGENT, "a1", 2)).extracting(MemoryDigest::id).containsExactly("d3", "d2");
        assertThat(digests.list(MemoryScope.AGENT, "a2", 10)).extracting(MemoryDigest::id).containsExactly("x1");
        assertThat(digests.list(MemoryScope.COMPANY, "acme", 10)).extracting(MemoryDigest::id).containsExactly("c1");

        assertThat(digests.pendingMerge(MemoryScope.AGENT, "a1")).extracting(MemoryDigest::id)
                .containsExactly("d2", "d3");

        // The first batch's facts were written; only the ones still waiting are retried.
        digests.markProduced(MemoryScope.AGENT, "a1", List.of("d2"));
        assertThat(digests.pendingMerge(MemoryScope.AGENT, "a1")).extracting(MemoryDigest::id).containsExactly("d3");
        assertThat(digests.list(MemoryScope.AGENT, "a1", 10)).filteredOn(d -> d.id().equals("d2"))
                .singleElement().extracting(MemoryDigest::status).isEqualTo(MemoryDigest.Status.PRODUCED);

        digests.softDeleteAll(MemoryScope.AGENT, "a1", "alice", "manual", now.plusSeconds(200));
        digests.softDeleteAll(MemoryScope.AGENT, "a1", "bob", "again", now.plusSeconds(201)); // first mark stays
        assertThat(digests.list(MemoryScope.AGENT, "a1", 10)).isEmpty();
        assertThat(digests.pendingMerge(MemoryScope.AGENT, "a1")).isEmpty();
        // The rows stay in place with who and why.
        assertThat(jdbc.queryForList("SELECT deleted_by, delete_reason FROM memory_digest WHERE scope = 'AGENT'"
                + " AND scope_id = 'a1' AND deleted_at IS NOT NULL")).hasSize(3).allSatisfy(row -> {
                    assertThat(row.get("deleted_by")).isEqualTo("alice");
                    assertThat(row.get("delete_reason")).isEqualTo("manual");
                });
        // A soft-deleted digest is no longer touched by markProduced.
        digests.markProduced(MemoryScope.AGENT, "a1", List.of("d3"));
        assertThat(jdbc.queryForObject("SELECT status FROM memory_digest WHERE id = 'd3'", String.class))
                .isEqualTo(MemoryDigest.Status.PENDING_MERGE.name());
        // Saving it again clears the mark.
        digests.save(d3);
        assertThat(digests.list(MemoryScope.AGENT, "a1", 10)).extracting(MemoryDigest::id).containsExactly("d3");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM memory_digest WHERE id = 'd3'"
                + " AND deleted_at IS NOT NULL", Integer.class)).isZero();
        assertThat(digests.list(MemoryScope.AGENT, "a2", 10)).hasSize(1);
        assertThat(digests.list(MemoryScope.COMPANY, "acme", 10)).hasSize(1);

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(digests.list(MemoryScope.AGENT, "a2", 10)).isEmpty();
            assertThat(digests.pendingMerge(MemoryScope.AGENT, "a1")).isEmpty();
            assertThat(digests.list(MemoryScope.COMPANY, "acme", 10)).isEmpty();
            digests.softDeleteAll(MemoryScope.AGENT, "a2", "other", "cross", now);
        });
        assertThat(digests.list(MemoryScope.AGENT, "a2", 10)).hasSize(1); // another company's soft delete missed it
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM memory_digest WHERE id = 'x1'", java.sql.Timestamp.class))
                .isNull();
    }

    @Test
    void savingTheSameDigestAgainUpdatesItsTextAndStatus() {
        JdbcTemplate jdbc = PgTestDb.fresh("memory-digest-update");
        PgMemoryDigestStore digests = new PgMemoryDigestStore(jdbc);
        Instant now = Instant.now();
        MemoryDigest first = digest("d1", MemoryScope.AGENT, "a1", "初稿", MemoryDigest.Status.PENDING_MERGE, now,
                now.plusSeconds(30));
        digests.save(first);
        digests.save(first.withDigestText("补上合并结果").withStatus(MemoryDigest.Status.PRODUCED));

        assertThat(digests.list(MemoryScope.AGENT, "a1", 10)).singleElement().satisfies(d -> {
            assertThat(d.digestText()).isEqualTo("补上合并结果");
            assertThat(d.status()).isEqualTo(MemoryDigest.Status.PRODUCED);
            assertThat(d.messageCount()).isEqualTo(2);
        });
    }
}
