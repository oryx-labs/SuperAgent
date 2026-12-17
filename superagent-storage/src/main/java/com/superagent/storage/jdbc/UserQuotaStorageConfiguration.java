package com.superagent.storage.jdbc;

import com.superagent.core.quota.UserQuotaStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link UserQuotaStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class UserQuotaStorageConfiguration {

    @Bean
    UserQuotaStore pgUserQuotaStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgUserQuotaStore(jdbc);
    }
}
