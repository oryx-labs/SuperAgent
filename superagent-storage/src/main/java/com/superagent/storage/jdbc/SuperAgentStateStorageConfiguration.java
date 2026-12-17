package com.superagent.storage.jdbc;

import com.superagent.core.agent.SuperAgentStateStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link SuperAgentStateStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class SuperAgentStateStorageConfiguration {

    @Bean
    SuperAgentStateStore pgSuperAgentStateStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgSuperAgentStateStore(jdbc);
    }
}
