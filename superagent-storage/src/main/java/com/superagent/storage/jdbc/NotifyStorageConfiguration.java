package com.superagent.storage.jdbc;

import com.superagent.core.notify.NotificationStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the unified notification store onto MySQL. */
@Configuration(proxyBeanMethods = false)
public class NotifyStorageConfiguration {

    @Bean
    NotificationStore mysqlNotificationStore(@Qualifier("mysqlJdbcTemplate") JdbcTemplate jdbc) {
        return new MysqlNotifyStore(jdbc);
    }
}
