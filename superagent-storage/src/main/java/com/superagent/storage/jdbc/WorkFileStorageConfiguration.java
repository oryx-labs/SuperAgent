package com.superagent.storage.jdbc;

import com.superagent.core.file.WorkFileStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link WorkFileStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class WorkFileStorageConfiguration {

    @Bean
    WorkFileStore pgWorkFileStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgWorkFileStore(jdbc);
    }
}
