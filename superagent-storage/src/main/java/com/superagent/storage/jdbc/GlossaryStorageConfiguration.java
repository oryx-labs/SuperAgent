package com.superagent.storage.jdbc;

import com.superagent.core.glossary.GlossaryStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC glossary store onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class GlossaryStorageConfiguration {

    @Bean
    GlossaryStore pgGlossaryStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgGlossaryStore(jdbc);
    }
}
