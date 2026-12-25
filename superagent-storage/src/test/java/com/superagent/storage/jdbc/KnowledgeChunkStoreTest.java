package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The built-in knowledge index on PostgreSQL: every word must pass the match, unindexed without pg_bigm. */
@ExtendWith(InCompany.class)
class KnowledgeChunkStoreTest {

    private final PgKnowledgeChunkStore store = new PgKnowledgeChunkStore(PgTestDb.fresh("chunks"));

    private static KnowledgeChunk chunk(String id, String text, String owner) {
        return new KnowledgeChunk(id, "builtin", "file", "f-" + id, 0, "标题 " + id, null, text, owner, null, null,
                Instant.now());
    }

    @Test
    void everyWordMustOccurAndWildcardsAreJustCharacters() {
        store.replaceSource("builtin", "file", "f-1", List.of(chunk("1", "部署步骤：先停服务，再备份数据库。", "ada")));
        store.replaceSource("builtin", "file", "f-2", List.of(chunk("2", "部署完成后检查日志。", "ada")));
        store.replaceSource("builtin", "file", "f-3", List.of(chunk("3", "折扣 50% 以内，key_name 不变", "ada")));

        assertThat(store.search("部署 备份", "ada", null, null, 10)).extracting(KnowledgeChunk::id).containsExactly("1");
        assertThat(store.search("部署", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                .containsExactlyInAnyOrder("1", "2");
        assertThat(store.search("%", "ada", null, null, 10)).extracting(KnowledgeChunk::id).containsExactly("3");
        assertThat(store.search("y_n", "ada", null, null, 10)).extracting(KnowledgeChunk::id).containsExactly("3");
        assertThat(store.search("+部署 -备份", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                .containsExactly("1"); // operators are dropped: both words are just words
        assertThat(store.search("   ", "ada", null, null, 10)).isEmpty();
    }

    @Test
    void onlyWhatThePersonMaySeeInTheirOwnCompany() {
        store.replaceSource("builtin", "file", "f-1", List.of(chunk("1", "季度预算", "ada")));
        assertThat(store.search("预算", "bob", null, null, 10)).isEmpty();
        TenantContext.run(InCompany.OTHER, () -> assertThat(store.search("预算", "ada", null, null, 10)).isEmpty());
        assertThat(store.search("预算", "ada", null, null, 10)).hasSize(1);
        // A colleague's file in the searcher's project is theirs to find; any other file of that colleague is not.
        assertThat(store.search("预算", "bob", null, null, List.of("f-1"), 10)).hasSize(1);
        assertThat(store.search("预算", "bob", null, null, List.of("f-9"), 10)).isEmpty();
    }

    @Test
    void titleAndSectionHeadingMatchesRankAboveBodyOnlyMatches() {
        Instant now = Instant.parse("2026-12-03T10:00:00Z");
        store.replaceSource("builtin", "file", "f-t", List.of(new KnowledgeChunk("t", "builtin", "file", "f-t", 0,
                "部署手册", null, "先备份，再升级。", "ada", null, null, now.plusSeconds(200))));
        store.replaceSource("builtin", "file", "f-h", List.of(new KnowledgeChunk("h", "builtin", "file", "f-h", 0,
                "手册", "章节：部署", "先备份。", "ada", null, null, now.plusSeconds(100))));
        store.replaceSource("builtin", "file", "f-b", List.of(new KnowledgeChunk("b", "builtin", "file", "f-b", 0,
                "杂记", null, "部署时先备份。", "ada", null, null, now.plusSeconds(300))));

        assertThat(store.search("部署", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                .containsExactly("t", "h", "b");
    }

    @Test
    void theQueryIsReadAsWords() {
        assertThat(PgKnowledgeChunkStore.words(" Deploy  \"部署\" (备份)* ")).containsExactly("deploy", "部署", "备份");
        assertThat(PgKnowledgeChunkStore.likePattern("50%_a!")).isEqualTo("%50!%!_a!!%");
    }
}
