package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpOperation;
import com.superagent.core.companymcp.CompanyMcpOperationStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The operations (tools) of the current company's built-in MCP systems. */
public class PgCompanyMcpOperationStore implements CompanyMcpOperationStore {

    private final JdbcTemplate jdbc;

    public PgCompanyMcpOperationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<CompanyMcpOperation> mapper = (rs, n) -> new CompanyMcpOperation(
            rs.getString("id"), rs.getString("system_id"), rs.getString("key"), rs.getString("name"),
            emptyToNull(rs.getString("description")), rs.getString("method"), rs.getString("path"),
            emptyToNull(rs.getString("params_schema")), emptyToNull(rs.getString("response_config")),
            rs.getString("risk"), rs.getBoolean("enabled"), emptyToNull(rs.getString("created_by")),
            emptyToNull(rs.getString("updated_by")), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    @Override
    public List<CompanyMcpOperation> list() {
        return jdbc.query("SELECT * FROM company_mcp_operation WHERE company_id = ? ORDER BY key", mapper,
                TenantSchema.company());
    }

    @Override
    public List<CompanyMcpOperation> ofSystem(String systemId) {
        return jdbc.query("SELECT * FROM company_mcp_operation WHERE company_id = ? AND system_id = ? ORDER BY key",
                mapper, TenantSchema.company(), systemId);
    }

    @Override
    public Optional<CompanyMcpOperation> find(String id) {
        return jdbc.query("SELECT * FROM company_mcp_operation WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<CompanyMcpOperation> findByKey(String key) {
        return jdbc.query("SELECT * FROM company_mcp_operation WHERE company_id = ? AND key = ?", mapper,
                TenantSchema.company(), key).stream().findFirst();
    }

    @Override
    public CompanyMcpOperation save(CompanyMcpOperation o) {
        String company = TenantSchema.company();
        Instant now = Instant.now();
        Instant created = o.createdAt() == null ? now : o.createdAt();
        Instant updated = o.updatedAt() == null ? now : o.updatedAt();
        jdbc.update("""
                INSERT INTO company_mcp_operation (company_id, id, system_id, key, name, description, method, path,
                  params_schema, response_config, risk, enabled, created_by, updated_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET system_id = EXCLUDED.system_id, key = EXCLUDED.key,
                  name = EXCLUDED.name, description = EXCLUDED.description, method = EXCLUDED.method,
                  path = EXCLUDED.path, params_schema = EXCLUDED.params_schema,
                  response_config = EXCLUDED.response_config, risk = EXCLUDED.risk, enabled = EXCLUDED.enabled,
                  updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
                """,
                company, o.id(), o.systemId(), o.key(), o.name(), emptyToNull(o.description()), o.method(), o.path(),
                emptyToNull(o.paramsSchema()), emptyToNull(o.responseConfig()), o.risk(), o.enabled(),
                emptyToNull(o.createdBy()), emptyToNull(o.updatedBy()), PgTime.ts(created), PgTime.ts(updated));
        return new CompanyMcpOperation(o.id(), o.systemId(), o.key(), o.name(), o.description(), o.method(), o.path(),
                o.paramsSchema(), o.responseConfig(), o.risk(), o.enabled(), o.createdBy(), o.updatedBy(), created,
                updated);
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM company_mcp_operation WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
