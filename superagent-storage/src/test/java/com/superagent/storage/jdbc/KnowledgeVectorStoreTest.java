package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore.ChunkVector;
import com.superagent.core.knowledge.KnowledgeChunkStore.VectorHit;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The built-in index's vectors: nearest first, only the caller's scope, never mixing models or dimensions. */
@ExtendWith(InCompany.class)
class KnowledgeVectorStoreTest {

    private final JdbcTemplate jdbc = PgTestDb.fresh("vectors");
    private final PgKnowledgeChunkStore store = new PgKnowledgeChunkStore(jdbc);

    private static KnowledgeChunk chunk(String id, String owner) {
        return new KnowledgeChunk(id, "builtin", "file", "f-" + id, 0, "标题 " + id, null, "正文 " + id, owner, null,
                null, Instant.now());
    }

    @Test
    void nearestFirstWithinTheCallersScope() {
        store.replaceSource("builtin", "file", "f-1", List.of(chunk("1", "ada")));
        store.replaceSource("builtin", "file", "f-2", List.of(chunk("2", "ada")));
        store.replaceSource("builtin", "file", "f-3", List.of(chunk("3", "ada")));
        store.saveVectors(List.of(
                new ChunkVector("1", "m", 2, new float[]{1, 0}),
                new ChunkVector("2", "m", 2, new float[]{0, 1}),
                new ChunkVector("3", "m", 2, new float[]{0.8f, 0.2f})));

        List<VectorHit> hits = store.searchVector(new float[]{1, 0}, "m", 2, "ada", null, null, 10);
        assertThat(hits).extracting(h -> h.chunk().id()).containsExactly("1", "3", "2");
        assertThat(hits.get(0).score()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(hits.get(2).score()).isCloseTo(0.0, org.assertj.core.data.Offset.offset(1e-6));

        assertThat(store.searchVector(new float[]{1, 0}, "m", 2, "bob", null, null, 10)).as("another person")
                .isEmpty();
        TenantContext.run(InCompany.OTHER, () ->
                assertThat(store.searchVector(new float[]{1, 0}, "m", 2, "ada", null, null, 10))
                        .as("another company").isEmpty());
        assertThat(store.searchVector(new float[]{1, 0}, "other-model", 2, "ada", null, null, 10))
                .as("another model's vectors are a different space").isEmpty();
    }

    @Test
    void chunksWithoutAVectorAreHowTheBackfillFindsThem() {
        store.replaceSource("builtin", "file", "f-1", List.of(chunk("1", "ada")));
        store.replaceSource("builtin", "file", "f-2", List.of(chunk("2", "ada")));
        store.saveVectors(List.of(new ChunkVector("1", "m", 2, new float[]{1, 0})));

        assertThat(store.missingVectors("m", 10)).extracting(KnowledgeChunk::id).containsExactly("2");
        store.saveVectors(List.of(new ChunkVector("2", "m", 2, new float[]{0, 1})));
        assertThat(store.missingVectors("m", 10)).isEmpty();
        assertThat(store.missingVectors("other-model", 10)).as("another model has none yet").hasSize(2);
    }

    @Test
    void aRemovedSourceTakesItsVectorsWithIt() {
        store.replaceSource("builtin", "file", "f-1", List.of(chunk("1", "ada")));
        store.saveVectors(List.of(new ChunkVector("1", "m", 2, new float[]{1, 0})));
        assertThat(vectors()).isEqualTo(1);

        store.deleteSource("builtin", "file", "f-1");
        assertThat(vectors()).isZero();
        assertThat(store.searchVector(new float[]{1, 0}, "m", 2, "ada", null, null, 10)).isEmpty();
    }

    @Test
    void sourcesAndVectorCoverageTellWhatIsIndexedAndWhatStillNeedsAVector() {
        store.replaceSource("builtin", "file", "f-1", List.of(chunk("1", "ada"), chunk("1b", "ada")));
        store.replaceSource("builtin", "file", "f-2", List.of(chunk("2", "ada")));
        store.replaceSource("builtin", "memory_fact", "m-1", List.of(
                new KnowledgeChunk("3", "builtin", "memory_fact", "m-1", 0, "记忆", null, "事实", "ada", null, null,
                        Instant.now())));
        store.saveVectors(List.of(new ChunkVector("1", "m", 2, new float[]{1, 0})));

        assertThat(store.sources("file")).containsExactly("f-1", "f-1b", "f-2");
        assertThat(store.sources("memory_fact")).containsExactly("m-1");
        assertThat(store.coverage("m")).isEqualTo(new com.superagent.core.knowledge.KnowledgeChunkStore.VectorCoverage(4, 1));
        assertThat(store.coverage("other-model")).isEqualTo(
                new com.superagent.core.knowledge.KnowledgeChunkStore.VectorCoverage(4, 0));
        assertThat(store.coverage(null)).isEqualTo(new com.superagent.core.knowledge.KnowledgeChunkStore.VectorCoverage(4, 0));
    }

    private long vectors() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_embedding WHERE company_id = ?", Long.class,
                TenantSchema.company());
    }
}
