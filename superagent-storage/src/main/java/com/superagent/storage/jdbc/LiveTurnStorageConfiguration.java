package com.superagent.storage.jdbc;

import com.superagent.core.chat.LiveTurnNotifier;
import com.superagent.core.chat.LiveTurnStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wires the live turns' store and its cross-router notifications onto PostgreSQL. */
@Configuration(proxyBeanMethods = false)
public class LiveTurnStorageConfiguration {

    @Bean
    LiveTurnStore pgLiveTurnStore(@Qualifier("pgJdbcTemplate") JdbcTemplate jdbc) {
        return new PgLiveTurnStore(jdbc);
    }

    @Bean(destroyMethod = "close")
    LiveTurnNotifier pgLiveTurnNotifier(
            @Value("${superagent.storage.pg.url:jdbc:postgresql://127.0.0.1:5432/superagent}") String url,
            @Value("${superagent.storage.pg.username:superagent}") String username,
            @Value("${superagent.storage.pg.password:}") String password) {
        return new PgLiveTurnNotifier(url, username, password);
    }
}
