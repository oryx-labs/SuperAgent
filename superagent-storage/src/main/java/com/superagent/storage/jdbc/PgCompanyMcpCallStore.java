package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpCall;
import com.superagent.core.companymcp.CompanyMcpCallStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The call log of the current company's built-in MCP tools. */
public class PgCompanyMcpCallStore implements CompanyMcpCallStore {

    private final JdbcTemplate jdbc;

    public PgCompanyMcpCallStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<CompanyMcpCall> mapper = (rs, n) -> new CompanyMcpCall(
            rs.getString("id"), rs.getString("system_id"), rs.getString("operation_id"), rs.getString("tool"),
            rs.getString("user_id"), rs.getString("agent_id"), rs.getString("run_kind"), rs.getBoolean("allowed"),
            rs.getString("reason"), rs.getString("status"),
            rs.getObject("http_status") == null ? null : rs.getInt("http_status"), rs.getLong("duration_ms"),
            rs.getString("params_digest"), PgTime.instant(rs, "created_at"), rs.getString("confirmed_by"));

    @Override
    public void append(CompanyMcpCall c) {
        Instant at = c.createdAt() == null ? Instant.now() : c.createdAt();
        jdbc.update("""
                INSERT INTO company_mcp_call (company_id, id, system_id, operation_id, tool, user_id, agent_id,
                  run_kind, allowed, reason, status, http_status, duration_ms, params_digest, created_at, confirmed_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, TenantSchema.company(), c.id(), c.systemId(), c.operationId(), c.tool(), c.userId(),
                c.agentId(), c.runKind(), c.allowed(), clip(c.reason(), 500), c.status(), c.httpStatus(),
                c.durationMs(), clip(c.paramsDigest(), 500), PgTime.ts(at), c.confirmedBy());
    }

    @Override
    public List<CompanyMcpCall> list(String systemId, String tool, String userId, String status, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM company_mcp_call WHERE company_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(TenantSchema.company());
        if (systemId != null && !systemId.isBlank()) {
            sql.append(" AND system_id = ?");
            args.add(systemId);
        }
        if (tool != null && !tool.isBlank()) {
            sql.append(" AND tool = ?");
            args.add(tool);
        }
        if (userId != null && !userId.isBlank()) {
            sql.append(" AND user_id = ?");
            args.add(userId);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            args.add(status);
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ?");
        args.add(Math.max(1, Math.min(limit, 500)));
        return jdbc.query(sql.toString(), mapper, args.toArray());
    }

    @Override
    public int deleteBefore(java.time.Instant cutoff) {
        if (cutoff == null) {
            return 0;
        }
        return jdbc.update("DELETE FROM company_mcp_call WHERE company_id = ? AND created_at < ?",
                TenantSchema.company(), PgTime.ts(cutoff));
    }

    private static String clip(String v, int max) {
        if (v == null) {
            return null;
        }
        return v.length() <= max ? v : v.substring(0, max);
    }
}
