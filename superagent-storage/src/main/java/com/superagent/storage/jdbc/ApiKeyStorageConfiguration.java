package com.superagent.storage.jdbc;

import com.superagent.core.apikey.ApiKeyModelStore;
import com.superagent.core.apikey.ApiKeyStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link ApiKeyStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class ApiKeyStorageConfiguration {

    @Bean
    ApiKeyStore pgApiKeyStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgApiKeyStore(jdbc);
    }

    @Bean
    ApiKeyModelStore pgApiKeyModelStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgApiKeyModelStore(jdbc);
    }
}
