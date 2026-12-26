package com.superagent.storage.jdbc;

import com.superagent.core.apitoken.ApiToken;
import com.superagent.core.apitoken.ApiTokenStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** Open API tokens. Platform data: no company policy, the token itself names the company. */
public class JdbcApiTokenStore implements ApiTokenStore {

    private static final String SELECT = "SELECT id, company_id, name, token_hash, prefix, user_id, created_by, "
            + "created_at, expires_at, revoked_at, last_used_at FROM api_access_token";

    private final JdbcTemplate jdbc;

    public JdbcApiTokenStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ApiToken> mapper = (rs, i) -> new ApiToken(rs.getString("id"),
            rs.getString("company_id"), rs.getString("name"), rs.getString("token_hash"), rs.getString("prefix"),
            rs.getString("user_id"), rs.getString("created_by"), PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "expires_at"), PgTime.instant(rs, "revoked_at"), PgTime.instant(rs, "last_used_at"));

    @Override
    public void create(ApiToken t) {
        jdbc.update("INSERT INTO api_access_token (id, company_id, name, token_hash, prefix, user_id, created_by, "
                        + "created_at, expires_at, revoked_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                t.id(), t.companyId(), t.name(), t.tokenHash(), t.prefix(), t.userId(), t.createdBy(),
                PgTime.ts(t.createdAt()), PgTime.ts(t.expiresAt()), PgTime.ts(t.revokedAt()), PgTime.ts(t.lastUsedAt()));
    }

    @Override
    public Optional<ApiToken> findById(String id) {
        return jdbc.query(SELECT + " WHERE id = ?", mapper, id).stream().findFirst();
    }

    @Override
    public Optional<ApiToken> findByHash(String tokenHash) {
        return jdbc.query(SELECT + " WHERE token_hash = ?", mapper, tokenHash).stream().findFirst();
    }

    @Override
    public List<ApiToken> listByCompany(String companyId) {
        return jdbc.query(SELECT + " WHERE company_id = ? ORDER BY created_at DESC", mapper, companyId);
    }

    @Override
    public void update(ApiToken t) {
        jdbc.update("UPDATE api_access_token SET name = ?, revoked_at = ?, last_used_at = ? WHERE id = ?",
                t.name(), PgTime.ts(t.revokedAt()), PgTime.ts(t.lastUsedAt()), t.id());
    }
}
