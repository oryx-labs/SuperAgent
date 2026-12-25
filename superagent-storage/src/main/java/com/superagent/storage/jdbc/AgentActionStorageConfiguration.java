package com.superagent.storage.jdbc;

import com.superagent.core.security.AgentActionStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link AgentActionStore} (business data, always PostgreSQL). */
@Configuration(proxyBeanMethods = false)
public class AgentActionStorageConfiguration {

    @Bean
    AgentActionStore pgAgentActionStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgAgentActionStore(jdbc);
    }
}
