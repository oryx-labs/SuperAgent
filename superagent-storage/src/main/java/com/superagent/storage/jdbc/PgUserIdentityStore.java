package com.superagent.storage.jdbc;

import com.superagent.core.user.IdentityAlreadyBoundException;
import com.superagent.core.user.UserIdentity;
import com.superagent.core.user.UserIdentityStore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/**
 * External identities (SSO accounts) bound to people. The primary key is the "one identity per employee and provider" rule; the unique key on
 * (company, provider, external_id) is the "one employee per external account" rule.
 */
public class PgUserIdentityStore implements UserIdentityStore {

    private final JdbcTemplate jdbc;

    public PgUserIdentityStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<UserIdentity> mapper = (rs, n) -> new UserIdentity(
            rs.getString("user_id"), rs.getString("provider"), rs.getString("external_id"),
            emptyToNull(rs.getString("display_name")), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    @Override
    public List<UserIdentity> listByUser(String userId) {
        return jdbc.query("SELECT * FROM user_identity WHERE company_id = ? AND user_id = ? ORDER BY provider", mapper,
                TenantSchema.company(), userId);
    }

    @Override
    public Optional<UserIdentity> find(String provider, String externalId) {
        return jdbc.query("SELECT * FROM user_identity WHERE company_id = ? AND provider = ? AND external_id = ?", mapper,
                TenantSchema.company(), provider, externalId).stream().findFirst();
    }

    @Override
    public void save(UserIdentity identity) {
        try {
            jdbc.update("INSERT INTO user_identity (company_id, user_id, provider, external_id, display_name,"
                            + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    TenantSchema.company(), identity.userId(), identity.provider(), identity.externalId(),
                    emptyToNull(identity.displayName()), PgTime.ts(identity.createdAt()), PgTime.ts(identity.updatedAt()));
        } catch (DuplicateKeyException duplicate) {
            throw new IdentityAlreadyBoundException("该外部身份已被绑定，请先解绑");
        }
    }

    @Override
    public boolean delete(String userId, String provider) {
        return jdbc.update("DELETE FROM user_identity WHERE company_id = ? AND user_id = ? AND provider = ?",
                TenantSchema.company(), userId, provider) > 0;
    }

    @Override
    public void deleteByUser(String userId) {
        jdbc.update("DELETE FROM user_identity WHERE company_id = ? AND user_id = ?", TenantSchema.company(), userId);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
