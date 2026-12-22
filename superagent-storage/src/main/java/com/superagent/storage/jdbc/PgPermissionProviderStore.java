package com.superagent.storage.jdbc;

import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Optional;

/** The current company's permission source configuration. */
public class PgPermissionProviderStore implements PermissionProviderStore {

    private final JdbcTemplate jdbc;

    public PgPermissionProviderStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<PermissionProviderConfig> mapper = (rs, n) -> new PermissionProviderConfig(
            rs.getString("company_id"), rs.getString("mode"), emptyToNull(rs.getString("endpoint")),
            rs.getString("auth_type"), emptyToNull(rs.getString("secret_cipher")), rs.getLong("timeout_ms"),
            rs.getLong("cache_ttl_ms"), rs.getBoolean("allow_private"), rs.getBoolean("local_deny"),
            emptyToNull(rs.getString("subject_mapping_json")), emptyToNull(rs.getString("updated_by")),
            PgTime.instant(rs, "updated_at"), rs.getString("preset"), emptyToNull(rs.getString("token_url")),
            emptyToNull(rs.getString("client_id")), emptyToNull(rs.getString("scope")));

    @Override
    public Optional<PermissionProviderConfig> find() {
        return jdbc.query("SELECT * FROM permission_provider_config WHERE company_id = ?", mapper,
                TenantSchema.company()).stream().findFirst();
    }

    @Override
    public PermissionProviderConfig save(PermissionProviderConfig c) {
        String company = TenantSchema.company();
        Instant at = c.updatedAt() == null ? Instant.now() : c.updatedAt();
        jdbc.update("""
                INSERT INTO permission_provider_config (company_id, mode, endpoint, auth_type, secret_cipher,
                  timeout_ms, cache_ttl_ms, allow_private, local_deny, subject_mapping_json, updated_by, updated_at,
                  preset, token_url, client_id, scope)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET mode = EXCLUDED.mode, endpoint = EXCLUDED.endpoint,
                  auth_type = EXCLUDED.auth_type, secret_cipher = EXCLUDED.secret_cipher,
                  timeout_ms = EXCLUDED.timeout_ms, cache_ttl_ms = EXCLUDED.cache_ttl_ms,
                  allow_private = EXCLUDED.allow_private, local_deny = EXCLUDED.local_deny,
                  subject_mapping_json = EXCLUDED.subject_mapping_json,
                  updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at, preset = EXCLUDED.preset,
                  token_url = EXCLUDED.token_url, client_id = EXCLUDED.client_id, scope = EXCLUDED.scope
                """,
                company, c.mode(), c.endpoint(), c.authType() == null ? "NONE" : c.authType(), c.secretCipher(),
                c.timeoutMs(), c.cacheTtlMs(), c.allowPrivate(), c.localDeny(), c.subjectMappingJson(), c.updatedBy(),
                PgTime.ts(at), c.presetOrDefault(), emptyToNull(c.tokenUrl()), emptyToNull(c.clientId()),
                emptyToNull(c.scope()));
        return new PermissionProviderConfig(company, c.mode(), c.endpoint(), c.authType(), c.secretCipher(),
                c.timeoutMs(), c.cacheTtlMs(), c.allowPrivate(), c.localDeny(), c.subjectMappingJson(), c.updatedBy(),
                at, c.presetOrDefault(), emptyToNull(c.tokenUrl()), emptyToNull(c.clientId()),
                emptyToNull(c.scope()));
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
