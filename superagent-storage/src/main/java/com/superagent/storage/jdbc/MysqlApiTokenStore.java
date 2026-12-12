package com.superagent.storage.jdbc;

import com.superagent.core.token.ApiToken;
import com.superagent.core.token.ApiTokenStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** MySQL tokens ({@code api_token}): hashes only, scoped to the company. */
public class MysqlApiTokenStore implements ApiTokenStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS api_token (
              company_id   VARCHAR(64)  NOT NULL,
              id           VARCHAR(64)  NOT NULL,
              token_hash   VARCHAR(64)  NOT NULL,
              type         VARCHAR(32)  NOT NULL,
              user_id      VARCHAR(64),
              agent_id     VARCHAR(64),
              scopes       VARCHAR(512),
              created_at   DATETIME(3)  NOT NULL,
              created_by   VARCHAR(64),
              expires_at   DATETIME(3),
              last_used_at DATETIME(3),
              revoked_at   DATETIME(3),
              PRIMARY KEY (company_id, id),
              UNIQUE KEY uq_api_token_hash (company_id, token_hash),
              KEY idx_api_token_user (company_id, user_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final JdbcTemplate jdbc;

    public MysqlApiTokenStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
    }

    @Override
    public ApiToken save(ApiToken t) {
        String company = TenantSchema.company();
        int updated = jdbc.update("UPDATE api_token SET token_hash = ?, type = ?, user_id = ?, agent_id = ?, scopes = ?,"
                        + " expires_at = ?, last_used_at = ?, revoked_at = ? WHERE company_id = ? AND id = ?",
                t.tokenHash(), t.type(), t.userId(), t.agentId(), String.join(",", t.scopes()),
                utc(t.expiresAt()), utc(t.lastUsedAt()), utc(t.revokedAt()), company, t.id());
        if (updated == 0) {
            jdbc.update("INSERT INTO api_token (company_id, id, token_hash, type, user_id, agent_id, scopes, created_at,"
                            + " created_by, expires_at, last_used_at, revoked_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    company, t.id(), t.tokenHash(), t.type(), t.userId(), t.agentId(), String.join(",", t.scopes()),
                    utc(t.createdAt()), t.createdBy(), utc(t.expiresAt()), utc(t.lastUsedAt()), utc(t.revokedAt()));
        }
        return t;
    }

    @Override
    public Optional<ApiToken> find(String id) {
        return jdbc.query("SELECT * FROM api_token WHERE company_id = ? AND id = ?",
                (rs, n) -> row(rs), TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<ApiToken> findByHash(String tokenHash) {
        return jdbc.query("SELECT * FROM api_token WHERE company_id = ? AND token_hash = ?",
                (rs, n) -> row(rs), TenantSchema.company(), tokenHash).stream().findFirst();
    }

    @Override
    public List<ApiToken> listByUser(String userId) {
        return jdbc.query("SELECT * FROM api_token WHERE company_id = ? AND user_id = ? ORDER BY created_at DESC",
                (rs, n) -> row(rs), TenantSchema.company(), userId);
    }

    @Override
    public void touch(String id, Instant usedAt) {
        jdbc.update("UPDATE api_token SET last_used_at = ? WHERE company_id = ? AND id = ?",
                utc(usedAt), TenantSchema.company(), id);
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM api_token WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private static ApiToken row(ResultSet rs) throws SQLException {
        return new ApiToken(rs.getString("id"), rs.getString("token_hash"), rs.getString("type"),
                rs.getString("user_id"), rs.getString("agent_id"), scopes(rs.getString("scopes")),
                instant(rs, "created_at"), rs.getString("created_by"), instant(rs, "expires_at"),
                instant(rs, "last_used_at"), instant(rs, "revoked_at"));
    }

    private static List<String> scopes(String csv) {
        return csv == null || csv.isBlank() ? List.of()
                : Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime ldt = rs.getObject(column, LocalDateTime.class);
        return ldt == null ? null : ldt.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
