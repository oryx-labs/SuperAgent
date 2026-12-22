package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpCallStore;
import com.superagent.core.companymcp.CompanyMcpConfirmationStore;
import com.superagent.core.companymcp.CompanyMcpCredentialStore;
import com.superagent.core.companymcp.CompanyMcpSystemTestStore;
import com.superagent.core.companymcp.CompanyMcpOperationStore;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the company built-in MCP stores onto PostgreSQL (docs/superagent-company-mcp.html). */
@Configuration(proxyBeanMethods = false)
public class CompanyMcpStorageConfiguration {

    @Bean
    CompanyMcpSystemStore pgCompanyMcpSystemStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgCompanyMcpSystemStore(jdbc);
    }

    @Bean
    CompanyMcpOperationStore pgCompanyMcpOperationStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgCompanyMcpOperationStore(jdbc);
    }

    @Bean
    CompanyMcpCallStore pgCompanyMcpCallStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgCompanyMcpCallStore(jdbc);
    }

    @Bean
    CompanyMcpConfirmationStore pgCompanyMcpConfirmationStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgCompanyMcpConfirmationStore(jdbc);
    }

    @Bean
    CompanyMcpCredentialStore pgCompanyMcpCredentialStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgCompanyMcpCredentialStore(jdbc);
    }

    @Bean
    CompanyMcpSystemTestStore pgCompanyMcpSystemTestStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgCompanyMcpSystemTestStore(jdbc);
    }
}
