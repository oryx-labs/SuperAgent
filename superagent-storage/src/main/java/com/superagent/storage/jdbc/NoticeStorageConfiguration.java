package com.superagent.storage.jdbc;

import com.superagent.core.notice.NoticeStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the JDBC {@link NoticeStore} onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class NoticeStorageConfiguration {

    @Bean
    NoticeStore pgNoticeStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgNoticeStore(jdbc);
    }
}
