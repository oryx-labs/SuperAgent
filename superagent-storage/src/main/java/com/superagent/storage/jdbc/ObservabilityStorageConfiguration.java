package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsExperimentStore;
import com.superagent.core.observability.ObservabilityStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the observability detail store onto MySQL, with an optional ClickHouse span mirror. */
@Configuration(proxyBeanMethods = false)
public class ObservabilityStorageConfiguration {

    @Bean
    ObservabilityStore mysqlObservabilityStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlObservabilityStore(jdbc);
    }

    @Bean
    com.superagent.core.observability.ObsStatsStore mysqlObsStatsStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlObsStatsStore(jdbc);
    }

    @Bean
    ObsExperimentStore mysqlObsExperimentStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlObsExperimentStore(jdbc);
    }

    /** Analytics=clickhouse: detail stays queryable in MySQL and is also written to ClickHouse. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "clickhouse")
    static class ClickHouseMirror {
        @Bean
        @Primary
        ObservabilityStore mirroringObservabilityStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate mysql,
                                                       @Qualifier("clickHouseJdbcTemplate") JdbcTemplate clickHouse) {
            return new MirroringObservabilityStore(new MysqlObservabilityStore(mysql),
                    new ClickHouseObsMirror(clickHouse));
        }
    }
}
