package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeChunk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The built-in knowledge search on PostgreSQL: Chinese and English alike by substring, every word required, and
 * chunks carrying some of the words ranked when none has them all. Runs with or without the pg_bigm extension.
 */
@ExtendWith(InCompany.class)
class KnowledgeFulltextAcceptanceIT {

    @Test
    void chineseAndEnglishAreFoundAndAnyWordAnswersWhenNoChunkHasAll() {
        JdbcTemplate jdbc = PgTestDb.fresh("knft");
        PgKnowledgeChunkStore store = new PgKnowledgeChunkStore(jdbc);

        put(store, "1", "部署步骤：先停服务，再备份数据库。部署前通知值班。");
        put(store, "2", "部署完成后检查日志。");
        put(store, "3", "The database backup runs nightly; restore it with the admin tool.");

        assertThat(store.search("部署 备份", "ada", null, null, 10)).extracting(KnowledgeChunk::id).containsExactly("1");
        assertThat(store.search("部署", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                .containsExactlyInAnyOrder("1", "2");
        assertThat(store.search("database backup", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                .containsExactly("3");
        // No chunk has both: any of them answers instead of nothing, the ones with more words first.
        assertThat(store.search("备份 nightly", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                .containsExactlyInAnyOrder("1", "3");
        // A one-character word is matched too (a 2-gram index can't serve it, the filter still applies).
        assertThat(store.search("部署 停", "ada", null, null, 10)).extracting(KnowledgeChunk::id).containsExactly("1");
        // Another person's chunks are out of scope.
        assertThat(store.search("部署", "bob", null, null, 10)).isEmpty();
    }

    private static void put(PgKnowledgeChunkStore store, String id, String text) {
        store.replaceSource("builtin", "file", "f-" + id, List.of(new KnowledgeChunk(id, "builtin", "file", "f-" + id, 0,
                "doc " + id, null, text, "ada", null, null, Instant.now())));
    }
}
