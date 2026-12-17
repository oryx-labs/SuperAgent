package com.superagent.storage.jdbc;

import com.superagent.core.usage.UsageStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link UsageStore} onto PostgreSQL, or onto ClickHouse when {@code superagent.storage.analytics=clickhouse} (analytics data). */
@Configuration(proxyBeanMethods = false)
public class UsageStorageConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "pg", matchIfMissing = true)
    static class Postgres {
        @Bean
        UsageStore pgUsageStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
            return new JdbcUsageStore(jdbc, null);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "clickhouse")
    static class ClickHouse {
        @Bean
        UsageStore clickHouseUsageStore(@Qualifier("clickHouseJdbcTemplate") JdbcTemplate jdbc) {
            return new JdbcUsageStore(jdbc, JdbcUsageStore.CLICKHOUSE_DDL);
        }
    }
}
