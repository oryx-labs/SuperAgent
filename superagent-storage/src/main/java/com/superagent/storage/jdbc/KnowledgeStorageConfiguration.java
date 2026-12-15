package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC knowledge stores onto MySQL. */
@Configuration(proxyBeanMethods = false)
public class KnowledgeStorageConfiguration {

    @Bean
    KnowledgeBaseStore mysqlKnowledgeBaseStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlKnowledgeBaseStore(jdbc);
    }

    @Bean
    KnowledgeChunkStore mysqlKnowledgeChunkStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlKnowledgeChunkStore(jdbc);
    }
}
