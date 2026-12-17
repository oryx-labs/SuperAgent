package com.superagent.storage.jdbc;

import com.superagent.core.notify.InboundTokenStore;
import com.superagent.core.notify.NotificationStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the unified notification store onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class NotifyStorageConfiguration {

    @Bean
    NotificationStore pgNotificationStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgNotifyStore(jdbc);
    }

    @Bean
    InboundTokenStore pgInboundTokenStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new JdbcInboundTokenStore(jdbc);
    }
}
