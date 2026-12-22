package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpSystemTest;
import com.superagent.core.companymcp.CompanyMcpSystemTestStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** The latest connectivity test per company MCP system. */
public class PgCompanyMcpSystemTestStore implements CompanyMcpSystemTestStore {

    private final JdbcTemplate jdbc;

    public PgCompanyMcpSystemTestStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<CompanyMcpSystemTest> mapper = (rs, n) -> new CompanyMcpSystemTest(
            rs.getString("system_id"), rs.getBoolean("ok"),
            rs.getObject("http_status") == null ? null : rs.getInt("http_status"), rs.getString("message"),
            rs.getLong("duration_ms"), rs.getString("tested_by"), PgTime.instant(rs, "tested_at"));

    @Override
    public void save(CompanyMcpSystemTest t) {
        String message = t.message() == null ? null : t.message().length() > 500 ? t.message().substring(0, 500)
                : t.message();
        jdbc.update("""
                INSERT INTO company_mcp_system_test (company_id, system_id, ok, http_status, message, duration_ms,
                  tested_by, tested_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, system_id) DO UPDATE SET ok = EXCLUDED.ok, http_status = EXCLUDED.http_status,
                  message = EXCLUDED.message, duration_ms = EXCLUDED.duration_ms, tested_by = EXCLUDED.tested_by,
                  tested_at = EXCLUDED.tested_at
                """, TenantSchema.company(), t.systemId(), t.ok(), t.httpStatus(), message, t.durationMs(),
                t.testedBy(), PgTime.ts(t.testedAt()));
    }

    @Override
    public Optional<CompanyMcpSystemTest> find(String systemId) {
        return jdbc.query("SELECT * FROM company_mcp_system_test WHERE company_id = ? AND system_id = ?", mapper,
                TenantSchema.company(), systemId).stream().findFirst();
    }

    @Override
    public List<CompanyMcpSystemTest> list() {
        return jdbc.query("SELECT * FROM company_mcp_system_test WHERE company_id = ?", mapper, TenantSchema.company());
    }

    @Override
    public void delete(String systemId) {
        jdbc.update("DELETE FROM company_mcp_system_test WHERE company_id = ? AND system_id = ?",
                TenantSchema.company(), systemId);
    }
}
