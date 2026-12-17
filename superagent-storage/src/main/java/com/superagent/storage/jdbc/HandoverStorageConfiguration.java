package com.superagent.storage.jdbc;

import com.superagent.core.handover.HandoverRecordStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link HandoverRecordStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class HandoverStorageConfiguration {

    @Bean
    HandoverRecordStore pgHandoverRecordStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgHandoverRecordStore(jdbc);
    }
}
