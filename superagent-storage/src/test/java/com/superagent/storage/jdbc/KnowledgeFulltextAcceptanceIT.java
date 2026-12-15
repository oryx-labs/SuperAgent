package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeChunk;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ngram FULLTEXT path on a real MySQL 8. Enable with {@code SUPERAGENT_MYSQL_ACCEPTANCE=1} (and
 * {@code SUPERAGENT_MYSQL_USER} / {@code SUPERAGENT_MYSQL_PASSWORD} when not root without a password).
 */
@ExtendWith(InCompany.class)
class KnowledgeFulltextAcceptanceIT {

    @Test
    void chineseAndEnglishAreRankedAndAnyWordAnswersWhenNoChunkHasAll() {
        Assumptions.assumeTrue("1".equals(System.getenv("SUPERAGENT_MYSQL_ACCEPTANCE")),
                "set SUPERAGENT_MYSQL_ACCEPTANCE=1 to run");
        String db = "sa_kn_ft_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        JdbcTemplate admin = jdbc("");
        admin.execute("CREATE DATABASE `" + db + "`");
        try {
            JdbcTemplate jdbc = jdbc(db);
            MysqlKnowledgeChunkStore store = new MysqlKnowledgeChunkStore(jdbc);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = "
                    + "DATABASE() AND index_name = ?", Integer.class, MysqlKnowledgeChunkStore.FULLTEXT_INDEX)).isPositive();

            put(store, "1", "部署步骤：先停服务，再备份数据库。部署前通知值班。");
            put(store, "2", "部署完成后检查日志。");
            put(store, "3", "The database backup runs nightly; restore it with the admin tool.");

            assertThat(store.search("部署 备份", "ada", null, null, 10)).extracting(KnowledgeChunk::id).containsExactly("1");
            assertThat(store.search("部署", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                    .containsExactly("1", "2"); // the one saying it twice ranks first
            // English words full of "a" stay searchable: the index has no stopwords.
            assertThat(store.search("database backup", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                    .containsExactly("3");
            // No chunk has both: any of them answers instead of nothing.
            assertThat(store.search("备份 nightly", "ada", null, null, 10)).extracting(KnowledgeChunk::id)
                    .containsExactlyInAnyOrder("1", "3");
            // A one-character word can't be a gram: it is still required, by LIKE.
            assertThat(store.search("部署 停", "ada", null, null, 10)).extracting(KnowledgeChunk::id).containsExactly("1");
        } finally {
            admin.execute("DROP DATABASE `" + db + "`");
        }
    }

    private static void put(MysqlKnowledgeChunkStore store, String id, String text) {
        store.replaceSource("builtin", "file", "f-" + id, List.of(new KnowledgeChunk(id, "builtin", "file", "f-" + id, 0,
                "doc " + id, null, text, "ada", null, null, Instant.now())));
    }

    private static JdbcTemplate jdbc(String db) {
        String user = System.getenv().getOrDefault("SUPERAGENT_MYSQL_USER", "root");
        String pass = System.getenv().getOrDefault("SUPERAGENT_MYSQL_PASSWORD", "");
        return new JdbcTemplate(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:3306/" + db
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true", user, pass));
    }
}
