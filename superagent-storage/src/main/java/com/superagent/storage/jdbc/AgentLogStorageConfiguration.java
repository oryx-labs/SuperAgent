package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentLogStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wires the JDBC {@link AgentLogStore} onto PostgreSQL, or onto ClickHouse when {@code superagent.storage.analytics=clickhouse}
 * (the run log is analytics data: append-only and high-volume).
 */
@Configuration(proxyBeanMethods = false)
public class AgentLogStorageConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "pg", matchIfMissing = true)
    static class Postgres {
        @Bean
        AgentLogStore pgAgentLogStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
            return new PgAgentLogStore(jdbc);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "clickhouse")
    static class ClickHouse {
        @Bean
        AgentLogStore clickHouseAgentLogStore(@Qualifier("clickHouseJdbcTemplate") JdbcTemplate jdbc) {
            return new ClickHouseAgentLogStore(jdbc);
        }
    }
}
