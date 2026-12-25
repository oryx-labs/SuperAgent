package com.superagent.platform.security;

import com.superagent.core.security.ProtectedOperation;
import com.superagent.core.security.ProtectedOperationStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Protected external operations: written down first, claimed once, reused by key on retry (§5.4). */
class ProtectedOperationsTest {

    /** In-memory store with the same conditional-update semantics as the JDBC one. */
    static final class MemStore implements ProtectedOperationStore {
        final Map<String, ProtectedOperation> rows = new LinkedHashMap<>();
        boolean failInsert;

        @Override public void insert(ProtectedOperation op) {
            if (failInsert) {
                throw new IllegalStateException("db down");
            }
            rows.put(op.id(), op);
        }
        @Override public Optional<ProtectedOperation> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<ProtectedOperation> findByKey(String key) {
            return rows.values().stream().filter(r -> r.operationKey().equals(key)).reduce((a, b) -> b);
        }
        @Override public boolean transition(String id, Set<String> from, String to, String approval,
                                            String externalId, String result, Instant now) {
            ProtectedOperation r = rows.get(id);
            if (r == null || !from.contains(r.status())) {
                return false;
            }
            rows.put(id, new ProtectedOperation(r.id(), r.operationKey(), r.taskId(), r.step(), r.userId(),
                    r.credential(), r.tool(), r.target(), r.paramsJson(), r.contentVersion(), to,
                    approval != null ? approval : r.approval(), externalId != null ? externalId : r.externalId(),
                    result != null ? result : r.result(), r.createdAt(), now));
            return true;
        }
        @Override public List<ProtectedOperation> expire(String cutoff, Instant now) {
            List<ProtectedOperation> out = new ArrayList<>();
            for (ProtectedOperation r : new ArrayList<>(rows.values())) {
                if (ProtectedOperation.EXECUTING.equals(r.status()) && r.updatedAt().isBefore(Instant.parse(cutoff))) {
                    transition(r.id(), Set.of(ProtectedOperation.EXECUTING), ProtectedOperation.UNKNOWN, null, null,
                            "timed out in EXECUTING", now);
                    out.add(r);
                }
            }
            return out;
        }
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ProtectedOperationStore> provider(ProtectedOperationStore store) {
        ObjectProvider<ProtectedOperationStore> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(store);
        return p;
    }

    @Test
    void anOperationIsWrittenBeforeItRunsClaimedOnceAndReusedByKeyOnRetry() {
        MemStore store = new MemStore();
        ProtectedOperations ops = new ProtectedOperations(provider(store));
        ProtectedOperation first = ops.open("task-1:merge:repo:main", "task-1", "deliver", "alice", "company",
                "git.merge", "repo → main", null, "abc123", false);
        assertThat(first.status()).isEqualTo(ProtectedOperation.APPROVED);

        // A retry of the same task operation gets the same row.
        ProtectedOperation again = ops.open("task-1:merge:repo:main", "task-1", "deliver", "alice", "company",
                "git.merge", "repo → main", null, "abc123", false);
        assertThat(again.id()).isEqualTo(first.id());

        assertThat(ops.claim(first.id())).isTrue();
        assertThat(ops.claim(first.id())).as("only one caller may execute it").isFalse();
        assertThat(ops.succeed(first.id(), null, "abc123")).isTrue();
        // After success the same key can't be claimed again (no duplicate external write).
        assertThat(ops.claim(first.id())).isFalse();
        assertThat(ops.find(first.id()).orElseThrow().status()).isEqualTo(ProtectedOperation.SUCCEEDED);
    }

    @Test
    void aFailedAttemptCanBeRetriedButAPendingOrUnknownOneCanNot() {
        MemStore store = new MemStore();
        ProtectedOperations ops = new ProtectedOperations(provider(store));
        ProtectedOperation needsOk = ops.open("k1", "t", "s", "u", "company", "git.push", "repo", null, "sha", true);
        assertThat(needsOk.status()).isEqualTo(ProtectedOperation.PENDING_APPROVAL);
        assertThat(ops.claim(needsOk.id())).isFalse();
        assertThat(ops.approve(needsOk.id(), "bob")).isTrue();
        assertThat(ops.claim(needsOk.id())).isTrue();
        assertThat(ops.fail(needsOk.id(), "HTTP 403")).isTrue();
        assertThat(ops.claim(needsOk.id())).as("a definite failure may be retried").isTrue();
        assertThat(ops.unknown(needsOk.id(), "timed out")).isTrue();
        assertThat(ops.claim(needsOk.id())).as("an unknown outcome is never sent again").isFalse();
        assertThat(ops.find(needsOk.id()).orElseThrow().status()).isEqualTo(ProtectedOperation.UNKNOWN);
    }

    @Test
    void anOperationLeftInExecutingPastItsGraceIsMovedToUnknown() {
        MemStore store = new MemStore();
        ProtectedOperations ops = new ProtectedOperations(provider(store));
        ProtectedOperation op = ops.open("k-exp", "t", "s", "u", "company", "git.push", "repo", null, "sha", false);
        assertThat(ops.claim(op.id())).isTrue();
        ProtectedOperation cur = store.rows.get(op.id());
        store.rows.put(op.id(), new ProtectedOperation(cur.id(), cur.operationKey(), cur.taskId(), cur.step(),
                cur.userId(), cur.credential(), cur.tool(), cur.target(), cur.paramsJson(), cur.contentVersion(),
                cur.status(), cur.approval(), cur.externalId(), cur.result(), cur.createdAt(),
                Instant.now().minus(Duration.ofHours(1))));

        assertThat(ops.expire()).isEqualTo(1);

        assertThat(ops.find(op.id()).orElseThrow().status()).isEqualTo(ProtectedOperation.UNKNOWN);
        assertThat(ops.claim(op.id())).as("an unknown outcome is never executed again").isFalse();
    }

    @Test
    void whenTheRecordCannotBeWrittenTheCallerIsToldAndMustNotExecute() {
        MemStore store = new MemStore();
        store.failInsert = true;
        ProtectedOperations ops = new ProtectedOperations(provider(store));
        assertThatThrownBy(() -> ops.open("k", "t", "s", "u", "company", "git.merge", "repo", null, "sha", false))
                .isInstanceOf(IllegalStateException.class);
    }
}
