package com.superagent.storage.jdbc;

import com.superagent.core.advancement.AdvancementStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link AdvancementStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class AdvancementStorageConfiguration {

    @Bean
    AdvancementStore pgAdvancementStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgAdvancementStore(jdbc);
    }
}
