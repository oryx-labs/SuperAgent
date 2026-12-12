package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgStore;
import com.superagent.core.org.OrgSyncConflictStore;
import com.superagent.core.org.OrgSyncEventStore;
import com.superagent.core.org.OrgSyncRunStore;
import com.superagent.core.org.PendingMemberStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link OrgStore} onto MySQL. */
@Configuration(proxyBeanMethods = false)
public class OrgStorageConfiguration {

    @Bean
    OrgStore mysqlOrgStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlOrgStore(jdbc);
    }

    @Bean
    OrgSyncRunStore mysqlOrgSyncRunStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlOrgSyncRunStore(jdbc);
    }

    @Bean
    PendingMemberStore mysqlPendingMemberStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlPendingMemberStore(jdbc);
    }

    @Bean
    OrgSyncConflictStore mysqlOrgSyncConflictStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlOrgSyncConflictStore(jdbc);
    }

    @Bean
    OrgSyncEventStore mysqlOrgSyncEventStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlOrgSyncEventStore(jdbc);
    }
}
