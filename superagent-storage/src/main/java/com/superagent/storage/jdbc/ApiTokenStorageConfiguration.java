package com.superagent.storage.jdbc;

import com.superagent.core.apitoken.ApiTokenStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the open API token store onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class ApiTokenStorageConfiguration {

    @Bean
    ApiTokenStore pgApiAccessTokenStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcApiTokenStore(jdbc);
    }
}
