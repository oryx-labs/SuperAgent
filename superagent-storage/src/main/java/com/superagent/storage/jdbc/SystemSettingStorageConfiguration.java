package com.superagent.storage.jdbc;

import com.superagent.core.settings.SystemSettingStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link SystemSettingStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class SystemSettingStorageConfiguration {

    @Bean
    SystemSettingStore pgSystemSettingStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgSystemSettingStore(jdbc);
    }
}
