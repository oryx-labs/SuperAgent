package com.superagent.storage.jdbc;

import com.superagent.core.skill.SkillDeletionStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link SkillDeletionStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class SkillDeletionStorageConfiguration {

    @Bean
    SkillDeletionStore pgSkillDeletionStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgSkillDeletionStore(jdbc);
    }
}
