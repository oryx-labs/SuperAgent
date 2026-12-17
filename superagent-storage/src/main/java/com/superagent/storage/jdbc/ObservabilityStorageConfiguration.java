package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsExperimentStore;
import com.superagent.core.observability.ObservabilityStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the observability detail store onto PostgreSQL, with an optional ClickHouse span mirror. */
@Configuration(proxyBeanMethods = false)
public class ObservabilityStorageConfiguration {

    @Bean
    ObservabilityStore pgObservabilityStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgObservabilityStore(jdbc);
    }

    @Bean
    com.superagent.core.observability.ObsStatsStore pgObsStatsStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgObsStatsStore(jdbc);
    }

    @Bean
    ObsExperimentStore pgObsExperimentStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgObsExperimentStore(jdbc);
    }

    /** Analytics=clickhouse: detail stays queryable in PostgreSQL and is also written to ClickHouse. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "clickhouse")
    static class ClickHouseMirror {
        @Bean
        @Primary
        ObservabilityStore mirroringObservabilityStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc,
                                                       @Qualifier("clickHouseJdbcTemplate") JdbcTemplate clickHouse) {
            return new MirroringObservabilityStore(new PgObservabilityStore(jdbc),
                    new ClickHouseObsMirror(clickHouse));
        }
    }
}
