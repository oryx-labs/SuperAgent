package com.superagent.storage.jdbc;

import com.superagent.core.gateway.GatewayUserKeyStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link GatewayUserKeyStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class GatewayStorageConfiguration {

    @Bean
    GatewayUserKeyStore pgGatewayUserKeyStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgGatewayUserKeyStore(jdbc);
    }
}
