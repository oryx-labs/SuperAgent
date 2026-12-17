package com.superagent.storage.jdbc;

import com.superagent.core.tenant.CompanyStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the {@link CompanyStore} onto the shared PostgreSQL database (companies are a platform table). */
@Configuration(proxyBeanMethods = false)
public class CompanyStorageConfiguration {

    @Bean
    CompanyStore pgCompanyStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcCompanyStore(jdbc);
    }
}
