package com.superagent.storage.jdbc;

import com.superagent.core.channel.EmployeeChannelIdentity;
import com.superagent.core.channel.EmployeeChannelIdentityStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Optional;

/** One encrypted token per employee and channel. */
public class PgEmployeeChannelIdentityStore implements EmployeeChannelIdentityStore {

    private final JdbcTemplate jdbc;

    public PgEmployeeChannelIdentityStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<EmployeeChannelIdentity> mapper = (rs, i) -> new EmployeeChannelIdentity(
            rs.getString("owner"), rs.getString("channel"), rs.getString("external_id"),
            rs.getString("token_cipher"), rs.getBoolean("enabled"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    @Override
    public Optional<EmployeeChannelIdentity> find(String owner, String channel) {
        return jdbc.query("SELECT * FROM channel_employee_identity WHERE company_id = ? AND owner = ? AND channel = ?",
                mapper, TenantSchema.company(), owner, channel).stream().findFirst();
    }

    @Override
    public void save(EmployeeChannelIdentity identity) {
        jdbc.update("INSERT INTO channel_employee_identity (company_id, owner, channel, external_id, token_cipher, "
                        + "enabled, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, owner, channel) DO UPDATE SET external_id = EXCLUDED.external_id,"
                        + " token_cipher = EXCLUDED.token_cipher, enabled = EXCLUDED.enabled,"
                        + " created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), identity.owner(), identity.channel(), identity.externalId(),
                identity.tokenCipher(), identity.enabled(), PgTime.ts(identity.createdAt()),
                PgTime.ts(identity.updatedAt()));
    }

    @Override
    public void delete(String owner, String channel) {
        jdbc.update("DELETE FROM channel_employee_identity WHERE company_id = ? AND owner = ? AND channel = ?",
                TenantSchema.company(), owner, channel);
    }
}
