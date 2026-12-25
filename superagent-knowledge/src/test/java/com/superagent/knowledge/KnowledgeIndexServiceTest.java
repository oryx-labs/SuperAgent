package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.knowledge.KnowledgeSourceState;
import com.superagent.core.knowledge.KnowledgeSourceStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class KnowledgeIndexServiceTest {

    @Test
    void splitsLongTextIntoOverlappingChunks() {
        String text = "a".repeat(2000);

        List<KnowledgeChunk> chunks = KnowledgeIndexService.chunk("file", "f1", "Doc", text, "ada", null, null,
                Instant.EPOCH);

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0).text()).hasSize(800);
        assertThat(chunks.get(1).text()).startsWith(text.substring(700, 800)); // the overlap
        assertThat(chunks.get(1).text()).hasSize(800);
        assertThat(chunks.get(2).text()).hasSize(600);
    }

    @Test
    void blankTextIndexesNothing() {
        assertThat(KnowledgeIndexService.chunk("file", "f1", "Doc", "   ", "ada", null, null, Instant.EPOCH)).isEmpty();
        assertThat(KnowledgeIndexService.chunk("file", "f1", "Doc", null, "ada", null, null, Instant.EPOCH)).isEmpty();
    }

    @Test
    void unchangedTextIsNotIndexedOrEmbeddedAgain() {
        List<KnowledgeChunk> stored = new ArrayList<>();
        int[] embedCalls = {0};
        KnowledgeIndexService index = new KnowledgeIndexService(new KnowledgeSearchServiceTest.Chunks() {
            @Override
            public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
                stored.clear();
                stored.addAll(chunks);
            }

            @Override
            public List<KnowledgeChunk> ofSource(String sourceType, String sourceId) {
                return List.copyOf(stored);
            }
        }, Embeddings.answering(new float[]{1, 0}, "m", 2, 5), (context, tokens) -> {
            embedCalls[0]++;
            return 0.0;
        });

        index.changed("file", "f1", "Doc", "部署步骤", "ada", null, null, Instant.EPOCH);
        index.changed("file", "f1", "Doc", "部署步骤", "ada", null, null, Instant.EPOCH);
        assertThat(embedCalls[0]).as("the same text is not embedded twice").isEqualTo(1);

        index.changed("file", "f1", "Doc", "部署步骤 v2", "ada", null, null, Instant.EPOCH);
        assertThat(embedCalls[0]).isEqualTo(2);
        assertThat(stored).extracting(KnowledgeChunk::text).containsExactly("部署步骤 v2");
    }

    @Test
    void theTextIsIndexedBeforeItsVectorsAreComputed() {
        List<KnowledgeChunk> stored = new ArrayList<>();
        int[] embedCalls = {0};
        KnowledgeIndexService index = new KnowledgeIndexService(new KnowledgeSearchServiceTest.Chunks() {
            @Override
            public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
                stored.addAll(chunks);
            }
        }, Embeddings.answering(new float[]{1, 0}, "m", 2, 5), (context, tokens) -> {
            embedCalls[0]++;
            return 0.0;
        });
        List<Runnable> later = new ArrayList<>();
        index.setEmbedder(later::add); // the running server: a thread of its own

        index.changed("file", "f1", "Doc", "部署步骤", "ada", null, null, Instant.EPOCH);

        assertThat(stored).as("an upload does not wait for the model").hasSize(1);
        assertThat(embedCalls[0]).isZero();
        later.forEach(Runnable::run);
        assertThat(embedCalls[0]).isEqualTo(1);
    }

    @Test
    void piecesBecomeOneChunkEachWithTheirOwnPlace() {
        List<KnowledgeChunk> stored = new ArrayList<>();
        KnowledgeIndexService index = new KnowledgeIndexService(new KnowledgeSearchServiceTest.Chunks() {
            @Override
            public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
                stored.clear();
                stored.addAll(chunks);
            }
        }, Embeddings.none(), (context, tokens) -> null);

        index.changedPieces("memory_fact", "a1", "Ada 的记忆", List.of(
                new KnowledgeIndex.Piece("用户偏好", "回答简短"),
                new KnowledgeIndex.Piece("工作约定", "提交信息用英文")),
                "ada", "a1", null, Instant.now());

        assertThat(stored).extracting(KnowledgeChunk::seq, KnowledgeChunk::locator, KnowledgeChunk::text)
                .containsExactly(tuple(0, "用户偏好", "回答简短"),
                        tuple(1, "工作约定", "提交信息用英文"));
    }

    @Test
    void piecesKeepTheirOwnPlaceAndALongPieceSaysWhichSlice() {
        List<KnowledgeChunk> stored = new ArrayList<>();
        KnowledgeIndexService index = new KnowledgeIndexService(new KnowledgeSearchServiceTest.Chunks() {
            @Override
            public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
                stored.clear();
                stored.addAll(chunks);
            }
        }, Embeddings.none(), (context, tokens) -> null);

        index.changedPieces("file", "f1", "手册", List.of(
                new KnowledgeIndex.Piece("第 1 页", "a".repeat(900)),
                new KnowledgeIndex.Piece(null, "没有位置的一段"),
                new KnowledgeIndex.Piece("第 2 页", "b")), "ada", null, null, Instant.now());

        assertThat(stored).extracting(KnowledgeChunk::seq, KnowledgeChunk::locator)
                .containsExactly(tuple(0, "第 1 页 · 1"), tuple(1, "第 1 页 · 2"), tuple(2, "第 1 段"),
                        tuple(3, "第 2 页"));
    }

    @Test
    void sourceStatesSayWhetherContentOrOnlyTheNameWentInAndRemovalsClearThem() {
        KnowledgeSearchServiceTest.Chunks chunks = new KnowledgeSearchServiceTest.Chunks() {
            @Override
            public List<String> sources(String sourceType) {
                return rows.stream().filter(c -> c.sourceType().equals(sourceType)).map(KnowledgeChunk::sourceId)
                        .distinct().sorted().toList();
            }
        };
        Map<String, KnowledgeSourceState> states = new LinkedHashMap<>();
        KnowledgeIndexService index = new KnowledgeIndexService(chunks, Embeddings.none(), (context, tokens) -> null);
        index.setSources(new KnowledgeSourceStore() {
            @Override public void save(KnowledgeSourceState s) { states.put(s.sourceType() + ":" + s.sourceId(), s); }
            @Override public Optional<KnowledgeSourceState> find(String t, String id) {
                return Optional.ofNullable(states.get(t + ":" + id));
            }
            @Override public Map<String, KnowledgeSourceState> find(String t, Collection<String> ids) {
                Map<String, KnowledgeSourceState> out = new LinkedHashMap<>();
                for (String id : ids) {
                    KnowledgeSourceState s = states.get(t + ":" + id);
                    if (s != null) out.put(id, s);
                }
                return out;
            }
            @Override public List<KnowledgeSourceState> list(String t) {
                return states.values().stream().filter(s -> s.sourceType().equals(t)).toList();
            }
            @Override public void remove(String t, String id) { states.remove(t + ":" + id); }
        });

        Instant at = Instant.parse("2026-12-18T00:00:00Z");
        index.changed("file", "f1", "手册.pdf", "部署步骤", "ada", null, null, at, true);
        index.changed("file", "f2", "图片.png", "图片.png", "ada", null, null, at, false);
        index.failed("file", "f3", "读不出文件");

        assertThat(index.state("file", "f1")).get().satisfies(s -> {
            assertThat(s.status()).isEqualTo(KnowledgeSourceState.Status.INDEXED);
            assertThat(s.chunks()).isEqualTo(1);
        });
        assertThat(index.state("file", "f2")).get().extracting(KnowledgeSourceState::status)
                .isEqualTo(KnowledgeSourceState.Status.NAME_ONLY);
        assertThat(index.state("file", "f3")).get().satisfies(s -> {
            assertThat(s.status()).isEqualTo(KnowledgeSourceState.Status.FAILED);
            assertThat(s.error()).isEqualTo("读不出文件");
        });
        assertThat(index.states("file", List.of("f1", "f2", "missing"))).containsOnlyKeys("f1", "f2");
        assertThat(index.indexedSources("file")).containsExactlyInAnyOrder("f1", "f2");

        index.removed("file", "f1");
        assertThat(index.state("file", "f1")).isEmpty();
        assertThat(index.indexedSources("file")).containsExactly("f2");

        index.changedPieces("memory_fact", "m1", "记忆", List.of(new KnowledgeIndex.Piece("偏好", "回答简短")),
                "ada", "a1", null, at);
        assertThat(index.state("memory_fact", "m1")).get().extracting(KnowledgeSourceState::status)
                .isEqualTo(KnowledgeSourceState.Status.INDEXED);
        index.changedPieces("memory_fact", "m1", "记忆", List.of(), "ada", "a1", null, at);
        assertThat(index.state("memory_fact", "m1")).isEmpty();
    }
}
