package com.superagent.storage.jdbc;

import com.superagent.core.worker.EmployeeDropStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link EmployeeDropStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class EmployeeDropStorageConfiguration {

    @Bean
    EmployeeDropStore pgEmployeeDropStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcEmployeeDropStore(jdbc);
    }
}
