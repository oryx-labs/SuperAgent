package com.superagent.storage.jdbc;

import com.superagent.core.provider.ModelProviderStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link ModelProviderStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class ModelProviderStorageConfiguration {

    @Bean
    ModelProviderStore pgModelProviderStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgModelProviderStore(jdbc);
    }
}
