package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeChunkStore.VectorHit;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Text matches and nearest vectors are merged by rank; without a model (or when it fails) text alone answers. */
class BuiltinKnowledgeSearcherTest {

    private static final KnowledgeSearchQuery QUERY =
            new KnowledgeSearchQuery("部署", List.of(), List.of(), "ada", null, null, 10, false);

    /** The text path returns {@code text}; the vector path returns {@code vector}, in that order. */
    private static class Chunks implements KnowledgeChunkStore {
        final List<KnowledgeChunk> text = new ArrayList<>();
        final List<VectorHit> vector = new ArrayList<>();

        @Override
        public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
        }

        @Override
        public void deleteSource(String baseId, String sourceType, String sourceId) {
        }

        @Override
        public List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId, int limit) {
            return text;
        }

        @Override
        public void saveVectors(List<ChunkVector> vectors) {
        }

        @Override
        public List<VectorHit> searchVector(float[] query, String model, int dim, String owner, String agentId,
                                            String projectId, int limit) {
            return vector;
        }

        @Override
        public List<KnowledgeChunk> missingVectors(String model, int limit) {
            return List.of();
        }
    }

    private final Chunks chunks = new Chunks();

    @Test
    void aChunkFoundByBothRanksAboveOneFoundByEither() {
        chunks.text.add(chunk("a", "部署步骤", "部署前通知值班"));
        chunks.text.add(chunk("c", "部署备份", "部署 备份"));
        chunks.vector.add(new VectorHit(chunk("b", "备份说明", "备份的做法"), 0.9));
        chunks.vector.add(new VectorHit(chunk("c", "部署备份", "部署 备份"), 0.8));

        List<KnowledgeHit> hits = new BuiltinKnowledgeSearcher(chunks, Embeddings.answering(new float[]{1, 0}, "m", 2))
                .search(QUERY);

        assertThat(hits).extracting(KnowledgeHit::ref)
                .containsExactly("file:c#0", "file:a#0", "file:b#0"); // both lists first, then the tie in list order
        assertThat(hits.get(0).score()).isGreaterThan(hits.get(1).score());
    }

    @Test
    void withoutAModelOrWhenItFailsTextAloneAnswers() {
        chunks.text.add(chunk("a", "部署步骤", "部署前通知值班"));
        chunks.vector.add(new VectorHit(chunk("b", "备份说明", "备份的做法"), 0.9));

        assertThat(new BuiltinKnowledgeSearcher(chunks, Embeddings.none()).search(QUERY))
                .extracting(KnowledgeHit::ref).containsExactly("file:a#0");
        assertThat(new BuiltinKnowledgeSearcher(chunks, Embeddings.failing("m", 2)).search(QUERY))
                .as("the endpoint failing is not a failed search")
                .extracting(KnowledgeHit::ref).containsExactly("file:a#0");
    }

    @Test
    void theSameScopeFiltersApplyToVectors() {
        chunks.vector.add(new VectorHit(new KnowledgeChunk("memory", "builtin", KnowledgeSearchQuery.MEMORY_FACT,
                "memory", 0, "记忆", null, "别的 Agent 的记忆", "ada", "other-agent", null, Instant.now()), 0.9));
        KnowledgeSearchQuery ownMemory =
                new KnowledgeSearchQuery("部署", List.of(), List.of(), "ada", "a1", null, 10, true);

        assertThat(new BuiltinKnowledgeSearcher(chunks, Embeddings.answering(new float[]{1, 0}, "m", 2))
                .search(ownMemory)).isEmpty();
    }

    @Test
    void theSearchesOwnEmbeddingIsBookedToWhoeverSearched() {
        chunks.vector.add(new VectorHit(chunk("b", "备份说明", "备份的做法"), 0.9));
        List<UsageContext> recorded = new ArrayList<>();
        UsageRecorder usage = (context, tokensJson) -> {
            recorded.add(context);
            return 0.0001;
        };

        new BuiltinKnowledgeSearcher(chunks, Embeddings.answering(new float[]{1, 0}, "m", 2, 37), usage)
                .search(QUERY);

        assertThat(recorded).singleElement().satisfies(c -> {
            assertThat(c.source()).isEqualTo(UsageContext.SOURCE_KNOWLEDGE_QUERY);
            assertThat(c.user()).isEqualTo("ada");
        });
    }

    @Test
    void withoutAModelNothingIsBooked() {
        chunks.vector.add(new VectorHit(chunk("b", "备份说明", "备份的做法"), 0.9));
        List<UsageContext> recorded = new ArrayList<>();
        UsageRecorder usage = (context, tokensJson) -> {
            recorded.add(context);
            return 0.0;
        };

        new BuiltinKnowledgeSearcher(chunks, Embeddings.none(), usage).search(QUERY);

        assertThat(recorded).isEmpty();
    }

    @Test
    void whenTextAloneFillsTheLimitTheQueryEmbeddingIsNotPaidFor() {
        KnowledgeSearchQuery two = new KnowledgeSearchQuery("部署", List.of(), List.of(), "ada", null, null, 2, false);
        chunks.text.add(chunk("a", "部署步骤", "部署前通知值班"));
        chunks.text.add(chunk("d", "部署回滚", "部署出问题就回滚"));
        chunks.vector.add(new VectorHit(chunk("b", "备份说明", "备份的做法"), 0.9));
        List<UsageContext> recorded = new ArrayList<>();
        UsageRecorder usage = (context, tokensJson) -> {
            recorded.add(context);
            return 0.0001;
        };

        List<KnowledgeHit> hits = new BuiltinKnowledgeSearcher(chunks, Embeddings.answering(new float[]{1, 0}, "m", 2),
                usage).search(two);

        assertThat(hits).extracting(KnowledgeHit::ref).containsExactly("file:a#0", "file:d#0");
        assertThat(recorded).as("keyword was enough").isEmpty();
    }

    @Test
    void vectorsOffKeepsTextOnlyAndSpendsNothing() {
        chunks.text.add(chunk("a", "部署步骤", "部署前通知值班"));
        chunks.vector.add(new VectorHit(chunk("b", "备份说明", "备份的做法"), 0.9));
        KnowledgeSearchSettings settings = new KnowledgeSearchSettings(Embeddings.settings());
        settings.save(new KnowledgeSearchSettings.Settings("off", 8, 300, 10));
        BuiltinKnowledgeSearcher searcher =
                new BuiltinKnowledgeSearcher(chunks, Embeddings.answering(new float[]{1, 0}, "m", 2));
        searcher.setSearchSettings(settings);

        assertThat(searcher.search(QUERY)).extracting(KnowledgeHit::ref).containsExactly("file:a#0");
    }

    @Test
    void theSnippetIsCutToTheConfiguredLength() {
        KnowledgeSearchSettings settings = new KnowledgeSearchSettings(Embeddings.settings());
        settings.save(new KnowledgeSearchSettings.Settings("off", 8, 40, 10));
        chunks.text.add(chunk("a", "部署步骤", "部署步骤：先停服务，再备份，然后升级依赖，最后重启，并观察日志十分钟"));
        BuiltinKnowledgeSearcher searcher = new BuiltinKnowledgeSearcher(chunks, Embeddings.none());
        searcher.setSearchSettings(settings);

        List<KnowledgeHit> hits = searcher.search(QUERY);

        assertThat(hits).singleElement().satisfies(h -> {
            assertThat(h.snippet()).hasSizeLessThanOrEqualTo(41).contains("部署");
        });
    }

    private static KnowledgeChunk chunk(String id, String title, String text) {
        return chunk(id, title, text, null);
    }

    private static KnowledgeChunk chunk(String id, String title, String text, String agentId) {
        return new KnowledgeChunk(id, "builtin", "file", id, 0, title, null, text, "ada", agentId, null, Instant.now());
    }
}
