package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskModelChoiceStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link TaskModelChoiceStore} and task turn runs onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class TaskModelChoiceStorageConfiguration {

    @Bean
    TaskModelChoiceStore pgTaskModelChoiceStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcTaskModelChoiceStore(jdbc);
    }

    @Bean
    com.superagent.core.task.TaskTurnRunStore pgTaskTurnRunStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcTaskTurnRunStore(jdbc);
    }
}
