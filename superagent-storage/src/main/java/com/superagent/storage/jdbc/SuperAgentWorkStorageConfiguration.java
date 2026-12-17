package com.superagent.storage.jdbc;

import com.superagent.core.agent.SuperAgentWorkStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link SuperAgentWorkStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class SuperAgentWorkStorageConfiguration {

    @Bean
    SuperAgentWorkStore pgSuperAgentWorkStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgSuperAgentWorkStore(jdbc);
    }
}
