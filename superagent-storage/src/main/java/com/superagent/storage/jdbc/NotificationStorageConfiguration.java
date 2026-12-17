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

/** Wires the JDBC {@link NotificationLogStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class NotificationStorageConfiguration {

    @Bean
    NotificationLogStore pgNotificationLogStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgNotificationLogStore(jdbc);
    }

    @Bean
    ChannelOutboxStore pgChannelOutboxStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgChannelOutboxStore(jdbc);
    }

    @Bean
    ChannelAttachmentStore pgChannelAttachmentStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgChannelAttachmentStore(jdbc);
    }

    @Bean
    ChannelBindAttemptStore pgChannelBindAttemptStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgChannelBindAttemptStore(jdbc);
    }

    @Bean
    ChannelLeaseStore pgChannelLeaseStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgChannelLeaseStore(jdbc);
    }

    @Bean
    ChannelChatBindingStore pgChannelChatBindingStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgChannelChatBindingStore(jdbc);
    }

    @Bean
    EmployeeChannelIdentityStore pgEmployeeChannelIdentityStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgEmployeeChannelIdentityStore(jdbc);
    }
}
