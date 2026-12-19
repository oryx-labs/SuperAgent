package com.superagent.storage.jdbc;

import com.superagent.core.gateway.GatewayUserKey;
import com.superagent.core.gateway.GatewayUserKeyStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Internal gateway keys ({@code gateway_user_key}): hashes only, scoped to the company. */
public class PgGatewayUserKeyStore implements GatewayUserKeyStore {

    private final JdbcTemplate jdbc;

    public PgGatewayUserKeyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public GatewayUserKey save(GatewayUserKey k) {
        String company = TenantSchema.company();
        int updated = jdbc.update("UPDATE gateway_user_key SET rotated_at = ?, revoked_at = ?, last_used_at = ?"
                        + " WHERE company_id = ? AND id = ?",
                PgTime.ts(k.rotatedAt()), PgTime.ts(k.revokedAt()), PgTime.ts(k.lastUsedAt()), company, k.id());
        if (updated == 0) {
            jdbc.update("INSERT INTO gateway_user_key (company_id, id, user_id, key_hash, created_at, rotated_at,"
                            + " revoked_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    company, k.id(), k.userId(), k.keyHash(), PgTime.ts(k.createdAt()), PgTime.ts(k.rotatedAt()),
                    PgTime.ts(k.revokedAt()), PgTime.ts(k.lastUsedAt()));
        }
        return k;
    }

    @Override
    public Optional<GatewayUserKey> find(String id) {
        return jdbc.query("SELECT * FROM gateway_user_key WHERE company_id = ? AND id = ?",
                (rs, n) -> row(rs), TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<GatewayUserKey> findActive(String userId) {
        return jdbc.query("SELECT * FROM gateway_user_key WHERE company_id = ? AND user_id = ? AND revoked_at IS NULL",
                (rs, n) -> row(rs), TenantSchema.company(), userId).stream().findFirst();
    }

    @Override
    public Optional<GatewayUserKey> findByHash(String keyHash) {
        return jdbc.query("SELECT * FROM gateway_user_key WHERE company_id = ? AND key_hash = ?",
                (rs, n) -> row(rs), TenantSchema.company(), keyHash).stream().findFirst();
    }

    @Override
    public List<GatewayUserKey> listAll() {
        return jdbc.query("SELECT * FROM gateway_user_key WHERE company_id = ? ORDER BY created_at DESC",
                (rs, n) -> row(rs), TenantSchema.company());
    }

    @Override
    public List<GatewayUserKey> listByUser(String userId) {
        return jdbc.query("SELECT * FROM gateway_user_key WHERE company_id = ? AND user_id = ?"
                        + " ORDER BY created_at DESC", (rs, n) -> row(rs), TenantSchema.company(), userId);
    }

    @Override
    public void touch(String id, Instant usedAt) {
        jdbc.update("UPDATE gateway_user_key SET last_used_at = ? WHERE company_id = ? AND id = ?",
                PgTime.ts(usedAt), TenantSchema.company(), id);
    }

    private static GatewayUserKey row(ResultSet rs) throws SQLException {
        return new GatewayUserKey(rs.getString("id"), rs.getString("user_id"), rs.getString("key_hash"),
                PgTime.instant(rs, "created_at"), PgTime.instant(rs, "rotated_at"),
                PgTime.instant(rs, "revoked_at"), PgTime.instant(rs, "last_used_at"));
    }
}
