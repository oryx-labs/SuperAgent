package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelLeaseStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

/**
 * One row per (company, channel). Taking an expired lease is an update; two instances racing both fall through
 * to the insert, and ON CONFLICT DO NOTHING lets exactly one win.
 */
public class PgChannelLeaseStore implements ChannelLeaseStore {

    private final JdbcTemplate jdbc;

    public PgChannelLeaseStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long acquire(String channel, String instance, Instant now, Instant expiresAt) {
        int updated = jdbc.update("UPDATE channel_lease SET instance = ?, expires_at = ?, updated_at = ?, "
                        + "version = version + 1 "
                        + "WHERE company_id = ? AND channel = ? AND (expires_at < ? OR instance = ?)",
                instance, PgTime.ts(expiresAt), PgTime.ts(now), TenantSchema.company(), channel, PgTime.ts(now),
                instance);
        if (updated == 1) {
            Long version = jdbc.queryForObject("SELECT version FROM channel_lease WHERE company_id = ? AND channel = ? "
                            + "AND instance = ?", Long.class, TenantSchema.company(), channel, instance);
            return version == null ? 0 : version;
        }
        int inserted = jdbc.update("INSERT INTO channel_lease (company_id, channel, instance, expires_at, updated_at, version) "
                        + "VALUES (?, ?, ?, ?, ?, 1) ON CONFLICT (company_id, channel) DO NOTHING",
                TenantSchema.company(), channel, instance, PgTime.ts(expiresAt), PgTime.ts(now));
        return inserted == 1 ? 1 : 0;
    }

    @Override
    public boolean renew(String channel, String instance, Instant now, Instant expiresAt) {
        return jdbc.update("UPDATE channel_lease SET expires_at = ?, updated_at = ? "
                        + "WHERE company_id = ? AND channel = ? AND instance = ?",
                PgTime.ts(expiresAt), PgTime.ts(now), TenantSchema.company(), channel, instance) == 1;
    }

    @Override
    public boolean owns(String channel, String instance, Instant now) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM channel_lease WHERE company_id = ? AND channel = ? "
                + "AND instance = ? AND expires_at >= ?", Integer.class,
                TenantSchema.company(), channel, instance, PgTime.ts(now));
        return n != null && n > 0;
    }

    @Override
    public boolean owns(String channel, String instance, Instant now, long version) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM channel_lease WHERE company_id = ? AND channel = ? "
                        + "AND instance = ? AND expires_at >= ? AND version = ?", Integer.class,
                TenantSchema.company(), channel, instance, PgTime.ts(now), version);
        return n != null && n > 0;
    }
}
