package com.superagent.storage.jdbc;

import com.superagent.core.worker.WorkerStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link WorkerStore} and employees' preferred Workers onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class WorkerStorageConfiguration {

    @Bean
    WorkerStore pgWorkerStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcWorkerStore(jdbc);
    }

    @Bean
    com.superagent.core.worker.PersonalWorkerTokenStore pgPersonalWorkerTokenStore(
            @Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcPersonalWorkerTokenStore(jdbc);
    }

    @Bean
    com.superagent.core.worker.WorkerPreferenceStore pgWorkerPreferenceStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcWorkerPreferenceStore(jdbc);
    }

    @Bean
    com.superagent.core.worker.RunLocationStore pgRunLocationStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcRunLocationStore(jdbc);
    }
}
