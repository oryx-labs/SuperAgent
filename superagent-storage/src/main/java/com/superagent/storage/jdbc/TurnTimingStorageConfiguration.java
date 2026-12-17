package com.superagent.storage.jdbc;

import com.superagent.core.timing.TurnTimingStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link TurnTimingStore} onto PostgreSQL, or onto ClickHouse when {@code superagent.storage.analytics=clickhouse} (analytics data). */
@Configuration(proxyBeanMethods = false)
public class TurnTimingStorageConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "pg", matchIfMissing = true)
    static class Postgres {
        @Bean
        TurnTimingStore pgTurnTimingStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
            return new PgTurnTimingStore(jdbc);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "clickhouse")
    static class ClickHouse {
        @Bean
        TurnTimingStore clickHouseTurnTimingStore(@Qualifier("clickHouseJdbcTemplate") JdbcTemplate jdbc) {
            return new ClickHouseTurnTimingStore(jdbc);
        }
    }
}
