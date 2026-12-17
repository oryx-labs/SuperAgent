package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentGroupStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link AgentGroupStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class AgentGroupStorageConfiguration {

    @Bean
    AgentGroupStore pgAgentGroupStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgAgentGroupStore(jdbc);
    }
}
