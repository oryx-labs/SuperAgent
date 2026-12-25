package com.superagent.storage.jdbc;

import com.superagent.core.memory.MemoryDigestStore;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemorySummaryStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC memory stores onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class MemoryStorageConfiguration {

    @Bean
    MemoryFactStore pgMemoryFactStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgMemoryFactStore(jdbc);
    }

    @Bean
    MemorySummaryStore pgMemorySummaryStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgMemorySummaryStore(jdbc);
    }

    @Bean
    MemoryEventStore pgMemoryEventStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgMemoryEventStore(jdbc);
    }

    @Bean
    MemoryDigestStore pgMemoryDigestStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgMemoryDigestStore(jdbc);
    }
}
