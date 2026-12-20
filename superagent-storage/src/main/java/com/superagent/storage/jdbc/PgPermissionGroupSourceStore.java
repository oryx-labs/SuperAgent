package com.superagent.storage.jdbc;

import com.superagent.core.permission.PermissionGroupSource;
import com.superagent.core.permission.PermissionGroupSourceStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Directories (SCIM / LDAP) the current company syncs external groups from. */
public class PgPermissionGroupSourceStore implements PermissionGroupSourceStore {

    private final JdbcTemplate jdbc;

    public PgPermissionGroupSourceStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<PermissionGroupSource> mapper = (rs, n) -> new PermissionGroupSource(
            rs.getString("id"), rs.getString("company_id"), rs.getString("kind"), rs.getBoolean("enabled"),
            rs.getString("endpoint"), emptyToNull(rs.getString("config_json")),
            emptyToNull(rs.getString("secret_cipher")), rs.getInt("sync_minutes"),
            rs.getTimestamp("last_sync_at") == null ? null : PgTime.instant(rs, "last_sync_at"),
            emptyToNull(rs.getString("last_status")), emptyToNull(rs.getString("last_error")),
            emptyToNull(rs.getString("updated_by")), PgTime.instant(rs, "updated_at"));

    @Override
    public List<PermissionGroupSource> list() {
        return jdbc.query("SELECT * FROM permission_group_source WHERE company_id = ? ORDER BY id", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<PermissionGroupSource> find(String id) {
        return jdbc.query("SELECT * FROM permission_group_source WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public PermissionGroupSource save(PermissionGroupSource s) {
        String company = TenantSchema.company();
        Instant at = s.updatedAt() == null ? Instant.now() : s.updatedAt();
        jdbc.update("""
                INSERT INTO permission_group_source (company_id, id, kind, enabled, endpoint, config_json,
                  secret_cipher, sync_minutes, last_sync_at, last_status, last_error, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET kind = EXCLUDED.kind, enabled = EXCLUDED.enabled,
                  endpoint = EXCLUDED.endpoint, config_json = EXCLUDED.config_json,
                  secret_cipher = EXCLUDED.secret_cipher, sync_minutes = EXCLUDED.sync_minutes,
                  last_sync_at = EXCLUDED.last_sync_at, last_status = EXCLUDED.last_status,
                  last_error = EXCLUDED.last_error, updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
                """,
                company, s.id(), s.kind(), s.enabled(), s.endpoint(), emptyToNull(s.configJson()),
                emptyToNull(s.secretCipher()), s.syncMinutes(),
                s.lastSyncAt() == null ? null : PgTime.ts(s.lastSyncAt()), emptyToNull(s.lastStatus()),
                emptyToNull(s.lastError()), emptyToNull(s.updatedBy()), PgTime.ts(at));
        return new PermissionGroupSource(s.id(), company, s.kind(), s.enabled(), s.endpoint(), s.configJson(),
                s.secretCipher(), s.syncMinutes(), s.lastSyncAt(), s.lastStatus(), s.lastError(), s.updatedBy(), at);
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM permission_group_source WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    @Override
    public void markSync(String id, Instant at, String status, String error) {
        jdbc.update("UPDATE permission_group_source SET last_sync_at = ?, last_status = ?, last_error = ? "
                + "WHERE company_id = ? AND id = ?", PgTime.ts(at), status, error, TenantSchema.company(), id);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
