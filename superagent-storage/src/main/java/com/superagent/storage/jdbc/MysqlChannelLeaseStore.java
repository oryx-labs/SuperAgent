package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelLeaseStore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * MySQL: one row per (company, channel). Taking an expired lease is an update; two instances racing both fall
 * through to the insert and exactly one wins.
 */
public class MysqlChannelLeaseStore implements ChannelLeaseStore {

    private final JdbcTemplate jdbc;

    public MysqlChannelLeaseStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS channel_lease (
                  company_id VARCHAR(64) NOT NULL,
                  channel    VARCHAR(32) NOT NULL,
                  instance   VARCHAR(64) NOT NULL,
                  expires_at DATETIME(3) NOT NULL,
                  updated_at DATETIME(3) NOT NULL,
                  version    BIGINT      NOT NULL DEFAULT 1,
                  PRIMARY KEY (company_id, channel)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        Integer version = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = SCHEMA() "
                + "AND LOWER(table_name) = 'channel_lease' AND LOWER(column_name) = 'version'", Integer.class);
        if (version == null || version == 0) {
            jdbc.execute("ALTER TABLE channel_lease ADD COLUMN version BIGINT NOT NULL DEFAULT 1");
        }
    }

    @Override
    public long acquire(String channel, String instance, Instant now, Instant expiresAt) {
        int updated = jdbc.update("UPDATE channel_lease SET instance = ?, expires_at = ?, updated_at = ?, "
                        + "version = version + 1 "
                        + "WHERE company_id = ? AND channel = ? AND (expires_at < ? OR instance = ?)",
                instance, utc(expiresAt), utc(now), TenantSchema.company(), channel, utc(now), instance);
        if (updated == 1) {
            Long version = jdbc.queryForObject("SELECT version FROM channel_lease WHERE company_id = ? AND channel = ? "
                            + "AND instance = ?", Long.class, TenantSchema.company(), channel, instance);
            return version == null ? 0 : version;
        }
        try {
            jdbc.update("INSERT INTO channel_lease (company_id, channel, instance, expires_at, updated_at, version) "
                            + "VALUES (?, ?, ?, ?, ?, 1)",
                    TenantSchema.company(), channel, instance, utc(expiresAt), utc(now));
            return 1;
        } catch (DuplicateKeyException raced) {
            return 0;
        }
    }

    @Override
    public boolean renew(String channel, String instance, Instant now, Instant expiresAt) {
        return jdbc.update("UPDATE channel_lease SET expires_at = ?, updated_at = ? "
                        + "WHERE company_id = ? AND channel = ? AND instance = ?",
                utc(expiresAt), utc(now), TenantSchema.company(), channel, instance) == 1;
    }

    @Override
    public boolean owns(String channel, String instance, Instant now) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM channel_lease WHERE company_id = ? AND channel = ? "
                + "AND instance = ? AND expires_at >= ?", Integer.class,
                TenantSchema.company(), channel, instance, utc(now));
        return n != null && n > 0;
    }

    @Override
    public boolean owns(String channel, String instance, Instant now, long version) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM channel_lease WHERE company_id = ? AND channel = ? "
                        + "AND instance = ? AND expires_at >= ? AND version = ?", Integer.class,
                TenantSchema.company(), channel, instance, utc(now), version);
        return n != null && n > 0;
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
