package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelAttachmentStore;
import com.superagent.core.channel.ChannelBindAttemptStore;
import com.superagent.core.channel.ChannelChatBindingStore;
import com.superagent.core.channel.ChannelLeaseStore;
import com.superagent.core.channel.ChannelOutboxStore;
import com.superagent.core.channel.EmployeeChannelIdentityStore;
import com.superagent.core.notify.NotificationLogStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link NotificationLogStore} onto MySQL. */
@Configuration(proxyBeanMethods = false)
public class NotificationStorageConfiguration {

    @Bean
    NotificationLogStore mysqlNotificationLogStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlNotificationLogStore(jdbc);
    }

    @Bean
    ChannelOutboxStore mysqlChannelOutboxStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlChannelOutboxStore(jdbc);
    }

    @Bean
    ChannelAttachmentStore mysqlChannelAttachmentStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlChannelAttachmentStore(jdbc);
    }

    @Bean
    ChannelBindAttemptStore mysqlChannelBindAttemptStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlChannelBindAttemptStore(jdbc);
    }

    @Bean
    ChannelLeaseStore mysqlChannelLeaseStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlChannelLeaseStore(jdbc);
    }

    @Bean
    ChannelChatBindingStore mysqlChannelChatBindingStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlChannelChatBindingStore(jdbc);
    }

    @Bean
    EmployeeChannelIdentityStore mysqlEmployeeChannelIdentityStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlEmployeeChannelIdentityStore(jdbc);
    }
}
