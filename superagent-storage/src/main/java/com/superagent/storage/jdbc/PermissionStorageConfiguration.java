package com.superagent.storage.jdbc;

import com.superagent.core.permission.PermissionGroupSourceStore;
import com.superagent.core.permission.PermissionGroupStore;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRuleStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the permission system's stores onto PostgreSQL (docs/superagent-permission.html). */
@Configuration(proxyBeanMethods = false)
public class PermissionStorageConfiguration {

    @Bean
    PermissionProviderStore pgPermissionProviderStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgPermissionProviderStore(jdbc);
    }

    @Bean
    PermissionRuleStore pgPermissionRuleStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgPermissionRuleStore(jdbc);
    }

    @Bean
    PermissionGroupStore pgPermissionGroupStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgPermissionGroupStore(jdbc);
    }

    @Bean
    PermissionGroupSourceStore pgPermissionGroupSourceStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgPermissionGroupSourceStore(jdbc);
    }
}
