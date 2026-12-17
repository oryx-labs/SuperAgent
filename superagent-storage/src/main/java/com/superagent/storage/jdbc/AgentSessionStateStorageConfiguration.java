package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentSessionStateStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link AgentSessionStateStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class AgentSessionStateStorageConfiguration {

    @Bean
    AgentSessionStateStore pgAgentSessionStateStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgAgentSessionStateStore(jdbc);
    }
}
