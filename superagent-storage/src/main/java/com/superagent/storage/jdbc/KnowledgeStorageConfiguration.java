package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeSourceStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC knowledge stores onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class KnowledgeStorageConfiguration {

    @Bean
    KnowledgeBaseStore pgKnowledgeBaseStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgKnowledgeBaseStore(jdbc);
    }

    @Bean
    KnowledgeChunkStore pgKnowledgeChunkStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgKnowledgeChunkStore(jdbc);
    }

    @Bean
    KnowledgeSourceStore pgKnowledgeSourceStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgKnowledgeSourceStore(jdbc);
    }
}
