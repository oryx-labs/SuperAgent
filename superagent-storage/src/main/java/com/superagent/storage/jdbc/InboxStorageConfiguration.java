package com.superagent.storage.jdbc;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the inbox stores (one bean implementing all three store interfaces) onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class InboxStorageConfiguration {

    @Bean
    PgInboxStore pgInboxStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgInboxStore(jdbc);
    }

    @Bean
    PgEventClusterStore pgEventClusterStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgEventClusterStore(jdbc);
    }

    @Bean
    PgEventDecisionStore pgEventDecisionStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgEventDecisionStore(jdbc);
    }

    @Bean
    PgEventLinkStore pgEventLinkStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgEventLinkStore(jdbc);
    }
}
