package com.superagent.storage.jdbc;

import com.superagent.core.file.FileUploadStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link FileUploadStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class FileUploadStorageConfiguration {

    @Bean
    FileUploadStore pgFileUploadStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcFileUploadStore(jdbc);
    }
}
