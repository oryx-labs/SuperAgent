package com.superagent.storage.jdbc;

import com.superagent.core.apikey.ApiKey;
import com.superagent.core.apikey.ApiKeyStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The company's shared API key pool, one row per key. */
public class PgApiKeyStore implements ApiKeyStore {

    private final JdbcTemplate jdbc;

    public PgApiKeyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ApiKey> mapper = (rs, i) -> new ApiKey(rs.getString("id"), rs.getString("name"),
            rs.getString("openai_base"), rs.getString("anthropic_base"), rs.getString("key_cipher"),
            rs.getBoolean("anthropic_bearer"), rs.getBoolean("enabled"), rs.getInt("priority"),
            rs.getString("status"), rs.getString("last_error"), PgTime.instant(rs, "checked_at"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"),
            rs.getString("cli_target"), rs.getString("codebuddy_base"));

    @Override
    public List<ApiKey> list() {
        return jdbc.query("SELECT * FROM api_key WHERE company_id = ? ORDER BY priority, created_at",
                mapper, TenantSchema.company());
    }

    @Override
    public Optional<ApiKey> find(String id) {
        List<ApiKey> rows = jdbc.query("SELECT * FROM api_key WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id);
        return rows.stream().findFirst();
    }

    @Override
    public ApiKey save(ApiKey k) {
        jdbc.update("INSERT INTO api_key (company_id, id, name, openai_base, anthropic_base, key_cipher, "
                        + "anthropic_bearer, enabled, priority, status, last_error, checked_at, created_at, updated_at, "
                        + "cli_target, codebuddy_base) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, id) DO UPDATE SET"
                        + " name = EXCLUDED.name, openai_base = EXCLUDED.openai_base,"
                        + " anthropic_base = EXCLUDED.anthropic_base, key_cipher = EXCLUDED.key_cipher,"
                        + " anthropic_bearer = EXCLUDED.anthropic_bearer, enabled = EXCLUDED.enabled,"
                        + " priority = EXCLUDED.priority, status = EXCLUDED.status, last_error = EXCLUDED.last_error,"
                        + " checked_at = EXCLUDED.checked_at, created_at = EXCLUDED.created_at,"
                        + " updated_at = EXCLUDED.updated_at, cli_target = EXCLUDED.cli_target,"
                        + " codebuddy_base = EXCLUDED.codebuddy_base",
                TenantSchema.company(), k.id(), k.name(), k.openaiBaseUrl(), k.anthropicBaseUrl(), k.keyCipher(),
                k.anthropicBearer(), k.enabled(), k.priority(), k.status(), k.lastError(),
                PgTime.ts(k.checkedAt()), PgTime.ts(k.createdAt()), PgTime.ts(k.updatedAt()),
                k.cliTarget(), k.codebuddyBaseUrl());
        return k;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM api_key WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

}
