package com.superagent.storage.jdbc;

import com.superagent.core.chat.ChatStore;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.connector.ConnectorCredentialStore;
import com.superagent.core.connector.ConnectorStore;
import com.superagent.core.task.TaskStore;
import com.superagent.core.task.TaskPhaseStore;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserStore;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The storage backends. Everything is kept in PostgreSQL: the business data always (its stores need transactions and
 * unique keys), and the analytics data (token usage, the agent run log, turn timings) by default too. Those
 * append-only, high-volume tables alone can go to ClickHouse with {@code superagent.storage.analytics=clickhouse};
 * only then is a ClickHouse connection opened. Spring Boot's {@code DataSourceAutoConfiguration} is excluded by the
 * server, so the pools are built here, and the schema is brought up to date by Flyway before any store gets the pool.
 */
@Configuration(proxyBeanMethods = false)
public class JdbcStorageConfiguration {

    private static final Logger log = LoggerFactory.getLogger(JdbcStorageConfiguration.class);

    private static HikariDataSource hikari(String url, String username, String password, String poolName,
                                           String initSql) {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(url);
        cfg.setUsername(username);
        cfg.setPassword(password);
        cfg.setPoolName(poolName);
        cfg.setMaximumPoolSize(8);
        if (initSql != null) {
            cfg.setConnectionInitSql(initSql);
        }
        return new HikariDataSource(cfg);
    }

    @Configuration(proxyBeanMethods = false)
    static class PgConfiguration {

        /**
         * The one pool every store uses. Flyway migrates the schema first, so no store can reach a table before it
         * exists. Sessions run in UTC: timestamps are stored as instants, and a session time zone would otherwise
         * shift any local date-time a store hands over. Connections are handed out through {@link TenantDataSource},
         * which sets {@code app.company_id} for the row-level security policies.
         */
        @Bean
        JdbcTemplate pgJdbcTemplate(
                @Value("${superagent.storage.pg.url:jdbc:postgresql://127.0.0.1:5432/superagent}") String url,
                @Value("${superagent.storage.pg.username:superagent}") String username,
                @Value("${superagent.storage.pg.password:}") String password) {
            log.info("PostgreSQL storage active, url={}", url);
            HikariDataSource pool = hikari(url, username, password, "superagent-pg", PgSchema.SESSION_INIT);
            PgSchema.migrateShared(pool);
            return new JdbcTemplate(new TenantDataSource(pool));
        }

        @Bean
        ChatStore pgChatStore(JdbcTemplate pgJdbcTemplate) {
            return new PgChatStore(pgJdbcTemplate);
        }

        @Bean
        AgentStore pgAgentStore(JdbcTemplate pgJdbcTemplate) {
            return new PgAgentStore(pgJdbcTemplate);
        }

        @Bean
        ConnectorStore pgConnectorStore(JdbcTemplate pgJdbcTemplate) {
            return new PgConnectorStore(pgJdbcTemplate);
        }

        @Bean
        ConnectorCredentialStore pgConnectorCredentialStore(JdbcTemplate pgJdbcTemplate) {
            return new PgConnectorCredentialStore(pgJdbcTemplate);
        }

        @Bean
        TaskStore pgTaskStore(JdbcTemplate pgJdbcTemplate) {
            return new PgTaskStore(pgJdbcTemplate);
        }

        @Bean
        TaskPhaseStore pgTaskPhaseStore(JdbcTemplate pgJdbcTemplate) {
            return new PgTaskPhaseStore(pgJdbcTemplate);
        }

        @Bean
        com.superagent.core.verification.VerificationStore pgVerificationStore(JdbcTemplate pgJdbcTemplate) {
            return new PgVerificationStore(pgJdbcTemplate);
        }

        @Bean
        com.superagent.core.audit.AuditEventStore pgAuditEventStore(JdbcTemplate pgJdbcTemplate) {
            return new PgAuditEventStore(pgJdbcTemplate);
        }

        @Bean
        com.superagent.core.security.ProtectedOperationStore pgProtectedOperationStore(JdbcTemplate pgJdbcTemplate) {
            return new PgProtectedOperationStore(pgJdbcTemplate);
        }

        @Bean
        UserStore pgUserStore(JdbcTemplate pgJdbcTemplate) {
            return new PgUserStore(pgJdbcTemplate);
        }

        @Bean
        UserIdentityStore pgUserIdentityStore(JdbcTemplate pgJdbcTemplate) {
            return new PgUserIdentityStore(pgJdbcTemplate);
        }

        @Bean
        com.superagent.core.token.ApiTokenStore pgApiTokenStore(JdbcTemplate pgJdbcTemplate) {
            return new PgApiTokenStore(pgJdbcTemplate);
        }

        @Bean
        com.superagent.core.invitation.InvitationStore pgInvitationStore(JdbcTemplate pgJdbcTemplate) {
            return new PgInvitationStore(pgJdbcTemplate);
        }

        @Bean
        com.superagent.core.mfa.MfaStore pgMfaStore(JdbcTemplate pgJdbcTemplate) {
            return new PgMfaStore(pgJdbcTemplate);
        }
    }

    /** ClickHouse, for the analytics tables only (see the class comment). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "superagent.storage.analytics", havingValue = "clickhouse")
    static class ClickHouseAnalyticsConfiguration {

        @Bean
        JdbcTemplate clickHouseJdbcTemplate(
                @Value("${superagent.storage.clickhouse.url:jdbc:ch://127.0.0.1:8123/superagent?compress=0}") String url,
                @Value("${superagent.storage.clickhouse.username:default}") String username,
                @Value("${superagent.storage.clickhouse.password:}") String password) {
            log.info("ClickHouse analytics storage active, url={}", url);
            return new JdbcTemplate(hikari(url, username, password, "superagent-clickhouse", null));
        }
    }
}
