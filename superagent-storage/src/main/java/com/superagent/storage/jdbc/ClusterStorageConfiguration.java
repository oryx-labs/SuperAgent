package com.superagent.storage.jdbc;

import com.superagent.core.auth.AuthAttemptStore;
import com.superagent.core.auth.OAuthStateStore;
import com.superagent.core.cluster.ClusterLeaseStore;
import com.superagent.core.cluster.ClusterNodeStore;
import com.superagent.core.gateway.GatewayLimitStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the cluster's shared coordination state onto PostgreSQL (nodes and leases in platform tables; OAuth/SSO states platform-wide; failed sign-ins and gateway counters per company). */
@Configuration(proxyBeanMethods = false)
public class ClusterStorageConfiguration {

    @Bean
    ClusterNodeStore pgClusterNodeStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgClusterNodeStore(jdbc);
    }

    @Bean
    ClusterLeaseStore pgClusterLeaseStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgClusterLeaseStore(jdbc);
    }

    @Bean
    AuthAttemptStore pgAuthAttemptStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgAuthAttemptStore(jdbc);
    }

    @Bean
    OAuthStateStore pgOAuthStateStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgOAuthStateStore(jdbc);
    }

    @Bean
    GatewayLimitStore pgGatewayLimitStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgGatewayLimitStore(jdbc);
    }
}
