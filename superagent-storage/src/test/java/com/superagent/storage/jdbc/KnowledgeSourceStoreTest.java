package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeSourceState;
import com.superagent.core.knowledge.KnowledgeSourceState.Status;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Index states of the built-in base's sources on PostgreSQL, per company. */
@ExtendWith(InCompany.class)
class KnowledgeSourceStoreTest {

    private final PgKnowledgeSourceStore store = new PgKnowledgeSourceStore(PgTestDb.fresh("ksrc"));

    @Test
    void statesAreKeptPerSourceAndOnlyForTheirCompany() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        KnowledgeSourceState indexed = new KnowledgeSourceState("file", "f1", Status.INDEXED, null, 2, now);
        store.save(indexed);
        store.save(new KnowledgeSourceState("file", "f2", Status.NAME_ONLY, null, 1, now));
        store.save(new KnowledgeSourceState("file", "f3", Status.FAILED, "权限不足，读不出文件", 0, now));
        store.save(new KnowledgeSourceState("memory_fact", "m1", Status.INDEXED, null, 1, now));

        assertThat(store.find("file", "f1")).get().satisfies(s -> {
            assertThat(s.status()).isEqualTo(Status.INDEXED);
            assertThat(s.chunks()).isEqualTo(2);
            assertThat(s.error()).isNull();
        });
        assertThat(store.find("file", "f3")).get().satisfies(s -> {
            assertThat(s.status()).isEqualTo(Status.FAILED);
            assertThat(s.error()).isEqualTo("权限不足，读不出文件");
        });
        assertThat(store.find("file", List.of("f1", "f3", "missing"))).containsOnlyKeys("f1", "f3")
                .containsEntry("f1", indexed);
        assertThat(store.find("file", List.of())).isEmpty();
        assertThat(store.list("file")).extracting(KnowledgeSourceState::sourceId)
                .containsExactlyInAnyOrder("f1", "f2", "f3");

        store.save(new KnowledgeSourceState("file", "f1", Status.INDEXED, null, 3, now)); // upsert
        assertThat(store.find("file", "f1").orElseThrow().chunks()).isEqualTo(3);

        store.remove("file", "f2");
        assertThat(store.find("file", "f2")).isEmpty();

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.find("file", "f1")).isEmpty();
            assertThat(store.find("file", List.of("f1"))).isEmpty();
            assertThat(store.list("file")).isEmpty();
        });
    }
}
