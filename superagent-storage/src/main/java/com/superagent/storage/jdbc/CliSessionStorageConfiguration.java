package com.superagent.storage.jdbc;

import com.superagent.core.chat.CliSessionStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link CliSessionStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class CliSessionStorageConfiguration {

    @Bean
    CliSessionStore pgCliSessionStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcCliSessionStore(jdbc);
    }
}
