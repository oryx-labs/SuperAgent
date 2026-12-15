package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The built-in knowledge index on H2 (MySQL mode): no FULLTEXT there, so this is the LIKE path every word must pass. */
@ExtendWith(InCompany.class)
class KnowledgeChunkStoreTest {

    private final MysqlKnowledgeChunkStore store = new MysqlKnowledgeChunkStore(new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:chunks-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "")));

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
    }

    @Test
    void theQueryIsReadAsWords() {
        assertThat(MysqlKnowledgeChunkStore.words(" Deploy  \"部署\" (备份)* ")).containsExactly("deploy", "部署", "备份");
        assertThat(MysqlKnowledgeChunkStore.likePattern("50%_a!")).isEqualTo("%50!%!_a!!%");
    }
}
