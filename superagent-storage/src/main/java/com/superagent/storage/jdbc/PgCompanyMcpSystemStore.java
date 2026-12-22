package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The current company's built-in MCP systems. */
public class PgCompanyMcpSystemStore implements CompanyMcpSystemStore {

    private final JdbcTemplate jdbc;

    public PgCompanyMcpSystemStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<CompanyMcpSystem> mapper = (rs, n) -> new CompanyMcpSystem(
            rs.getString("id"), rs.getString("name"), emptyToNull(rs.getString("description")),
            emptyToNull(rs.getString("category")), rs.getString("base_url"), rs.getString("auth_method"),
            emptyToNull(rs.getString("credential_cipher")), emptyToNull(rs.getString("config_json")),
            rs.getBoolean("enabled"), emptyToNull(rs.getString("created_by")),
            emptyToNull(rs.getString("updated_by")), PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"));

    @Override
    public List<CompanyMcpSystem> list() {
        return jdbc.query("SELECT * FROM company_mcp_system WHERE company_id = ? ORDER BY name, id", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<CompanyMcpSystem> find(String id) {
        return jdbc.query("SELECT * FROM company_mcp_system WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public CompanyMcpSystem save(CompanyMcpSystem s) {
        String company = TenantSchema.company();
        Instant now = Instant.now();
        Instant created = s.createdAt() == null ? now : s.createdAt();
        Instant updated = s.updatedAt() == null ? now : s.updatedAt();
        jdbc.update("""
                INSERT INTO company_mcp_system (company_id, id, name, description, category, base_url, auth_method,
                  credential_cipher, config_json, enabled, created_by, updated_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET name = EXCLUDED.name,
                  description = EXCLUDED.description, category = EXCLUDED.category, base_url = EXCLUDED.base_url,
                  auth_method = EXCLUDED.auth_method, credential_cipher = EXCLUDED.credential_cipher,
                  config_json = EXCLUDED.config_json, enabled = EXCLUDED.enabled,
                  updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
                """,
                company, s.id(), s.name(), emptyToNull(s.description()), emptyToNull(s.category()), s.baseUrl(),
                s.authMethod() == null ? CompanyMcpSystem.AUTH_NONE : s.authMethod(), emptyToNull(s.credentialCipher()),
                emptyToNull(s.configJson()), s.enabled(), emptyToNull(s.createdBy()), emptyToNull(s.updatedBy()),
                PgTime.ts(created), PgTime.ts(updated));
        return new CompanyMcpSystem(s.id(), s.name(), s.description(), s.category(), s.baseUrl(), s.authMethod(),
                s.credentialCipher(), s.configJson(), s.enabled(), s.createdBy(), s.updatedBy(), created, updated);
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM company_mcp_operation WHERE company_id = ? AND system_id = ?", TenantSchema.company(),
                id);
        jdbc.update("DELETE FROM company_mcp_system WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
