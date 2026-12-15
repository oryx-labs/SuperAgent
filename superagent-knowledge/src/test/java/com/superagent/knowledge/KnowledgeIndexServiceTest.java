package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeIndex;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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
    void piecesBecomeOneChunkEachWithTheirOwnPlace() {
        List<KnowledgeChunk> stored = new ArrayList<>();
        KnowledgeIndexService index = new KnowledgeIndexService(new KnowledgeSearchServiceTest.Chunks() {
            @Override
            public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
                stored.clear();
                stored.addAll(chunks);
            }
        });

        index.changedPieces("memory_fact", "a1", "Ada 的记忆", List.of(
                new KnowledgeIndex.Piece("用户偏好", "回答简短"),
                new KnowledgeIndex.Piece("工作约定", "提交信息用英文")),
                "ada", "a1", null, Instant.now());

        assertThat(stored).extracting(KnowledgeChunk::seq, KnowledgeChunk::locator, KnowledgeChunk::text)
                .containsExactly(tuple(0, "用户偏好", "回答简短"),
                        tuple(1, "工作约定", "提交信息用英文"));
    }
}
