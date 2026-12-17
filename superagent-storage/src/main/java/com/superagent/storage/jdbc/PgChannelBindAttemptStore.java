package com.superagent.storage.jdbc;

import com.superagent.core.channel.ChannelBindAttemptStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

/** Wrong "绑定 code" guesses, kept so a restart doesn't hand a guesser a fresh allowance. */
public class PgChannelBindAttemptStore implements ChannelBindAttemptStore {

    private final JdbcTemplate jdbc;

    public PgChannelBindAttemptStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
        Integer n = jdbc.queryForObject("INSERT INTO channel_bind_attempt (company_id, channel, external_id, failures, updated_at) "
                        + "VALUES (?, ?, ?, 1, ?) ON CONFLICT (company_id, channel, external_id) DO UPDATE SET"
                        + " failures = channel_bind_attempt.failures + 1, updated_at = EXCLUDED.updated_at"
                        + " RETURNING failures",
                Integer.class, TenantSchema.company(), channel, externalId, PgTime.ts(Instant.now()));
        return n == null ? 1 : n;
    }

    @Override
    public void clear(String channel, String externalId) {
        jdbc.update("DELETE FROM channel_bind_attempt WHERE company_id = ? AND channel = ? AND external_id = ?",
                TenantSchema.company(), channel, externalId);
    }
}
