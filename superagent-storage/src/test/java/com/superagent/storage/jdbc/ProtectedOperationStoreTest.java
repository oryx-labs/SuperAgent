package com.superagent.storage.jdbc;

import com.superagent.core.security.ProtectedOperation;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Protected external operations on PostgreSQL: recorded, claimed by a conditional update, per company. */
@ExtendWith(InCompany.class)
class ProtectedOperationStoreTest {

    private static ProtectedOperation op(String id, String key, String status, Instant at) {
        return new ProtectedOperation(id, key, "task-1", "deliver", "alice", "company", "git.merge", "repo",
                "{\"a\":1}", "sha1", status, null, null, null, at, at);
    }

    @Test
    void anOperationIsClaimedOnceAndLeavesExecutingOnlyOnce() {
        JdbcTemplate jdbc = PgTestDb.fresh("protected-op");
        PgProtectedOperationStore store = new PgProtectedOperationStore(jdbc);
        Instant now = Instant.now();
        store.insert(op("op1", "task-1:merge:repo", ProtectedOperation.APPROVED, now));

        assertThat(store.find("op1")).get().extracting(ProtectedOperation::status)
                .isEqualTo(ProtectedOperation.APPROVED);
        assertThat(store.findByKey("task-1:merge:repo")).isPresent();

        // claim: approval / externalId / result are null — these must reach the database as NULL, not throw.
        assertThat(store.transition("op1", Set.of(ProtectedOperation.APPROVED), ProtectedOperation.EXECUTING, null,
                null, null, now.plusSeconds(1))).isTrue();
        assertThat(store.transition("op1", Set.of(ProtectedOperation.APPROVED), ProtectedOperation.EXECUTING, null,
                null, null, now.plusSeconds(2))).as("already claimed").isFalse();
        assertThat(store.transition("op1", Set.of(ProtectedOperation.EXECUTING), ProtectedOperation.SUCCEEDED, null,
                "sha1", "ok", now.plusSeconds(3))).isTrue();
        assertThat(store.find("op1")).get().satisfies(o -> {
            assertThat(o.status()).isEqualTo(ProtectedOperation.SUCCEEDED);
            assertThat(o.externalId()).isEqualTo("sha1");
            assertThat(o.result()).isEqualTo("ok");
        });

        // Another company sees nothing; its claims change nothing.
        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.find("op1")).isEmpty();
            assertThat(store.findByKey("task-1:merge:repo")).isEmpty();
            assertThat(store.transition("op1", Set.of(ProtectedOperation.SUCCEEDED), ProtectedOperation.FAILED, null,
                    null, null, now)).isFalse();
        });
    }

    @Test
    void anOperationLeftInExecutingPastTheCutoffBecomesUnknown() {
        JdbcTemplate jdbc = PgTestDb.fresh("protected-op-expire");
        PgProtectedOperationStore store = new PgProtectedOperationStore(jdbc);
        Instant now = Instant.now();
        store.insert(op("old", "k-old", ProtectedOperation.EXECUTING, now.minusSeconds(3600)));
        store.insert(op("fresh", "k-fresh", ProtectedOperation.EXECUTING, now));

        assertThat(store.expire(now.minusSeconds(600).toString(), now)).extracting(ProtectedOperation::id)
                .containsExactly("old");
        assertThat(store.find("old")).get().extracting(ProtectedOperation::status)
                .isEqualTo(ProtectedOperation.UNKNOWN);
        assertThat(store.find("fresh")).get().extracting(ProtectedOperation::status)
                .isEqualTo(ProtectedOperation.EXECUTING);
    }
}
