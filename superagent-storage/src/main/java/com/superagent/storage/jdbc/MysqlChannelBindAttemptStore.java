package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelBindAttemptStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** MySQL: wrong "绑定 code" guesses, kept so a restart doesn't hand a guesser a fresh allowance. */
public class MysqlChannelBindAttemptStore implements ChannelBindAttemptStore {

    private final JdbcTemplate jdbc;

    public MysqlChannelBindAttemptStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS channel_bind_attempt (
                  company_id  VARCHAR(64)  NOT NULL,
                  channel     VARCHAR(32)  NOT NULL,
                  external_id VARCHAR(128) NOT NULL,
                  failures    INT          NOT NULL,
                  updated_at  DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, channel, external_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    @Override
    public int failures(String channel, String externalId) {
        Integer n = jdbc.query("SELECT failures FROM channel_bind_attempt WHERE company_id = ? AND channel = ? "
                                + "AND external_id = ?", rs -> rs.next() ? rs.getInt(1) : null,
                TenantSchema.company(), channel, externalId);
        return n == null ? 0 : n;
    }

    @Override
    public int increment(String channel, String externalId) {
        LocalDateTime now = LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
        jdbc.update("INSERT INTO channel_bind_attempt (company_id, channel, external_id, failures, updated_at) "
                        + "VALUES (?, ?, ?, 1, ?) ON DUPLICATE KEY UPDATE failures = failures + 1, updated_at = ?",
                TenantSchema.company(), channel, externalId, now, now);
        return failures(channel, externalId);
    }

    @Override
    public void clear(String channel, String externalId) {
        jdbc.update("DELETE FROM channel_bind_attempt WHERE company_id = ? AND channel = ? AND external_id = ?",
                TenantSchema.company(), channel, externalId);
    }
}
