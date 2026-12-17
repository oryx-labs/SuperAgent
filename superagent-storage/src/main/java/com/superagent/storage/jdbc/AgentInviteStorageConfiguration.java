package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentInviteStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link AgentInviteStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class AgentInviteStorageConfiguration {

    @Bean
    AgentInviteStore pgAgentInviteStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgAgentInviteStore(jdbc);
    }
}
