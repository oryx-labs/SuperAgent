package com.superagent.storage.jdbc;

import com.superagent.core.sandbox.SandboxStore;
import com.superagent.core.sandbox.SandboxUsageStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the persistent sandbox stores onto PostgreSQL (docs/superagent-runtime-isolation.html §16). */
@Configuration(proxyBeanMethods = false)
public class SandboxStorageConfiguration {

    @Bean
    SandboxStore pgSandboxStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgSandboxStore(jdbc);
    }

    @Bean
    SandboxUsageStore pgSandboxUsageStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgSandboxUsageStore(jdbc);
    }
}
