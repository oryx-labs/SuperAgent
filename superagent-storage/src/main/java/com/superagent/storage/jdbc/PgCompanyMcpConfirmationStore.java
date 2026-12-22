package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpConfirmation;
import com.superagent.core.companymcp.CompanyMcpConfirmationStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Confirmations of write / destructive company MCP calls, waiting for their initiator. */
public class PgCompanyMcpConfirmationStore implements CompanyMcpConfirmationStore {

    private final JdbcTemplate jdbc;

    public PgCompanyMcpConfirmationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<CompanyMcpConfirmation> mapper = (rs, n) -> new CompanyMcpConfirmation(
            rs.getString("id"), rs.getString("system_id"), rs.getString("operation_id"), rs.getString("tool"),
            rs.getString("risk"), rs.getString("scope_key"), rs.getString("args_hash"),
            emptyToNull(rs.getString("params_digest")), rs.getString("requester"), emptyToNull(rs.getString("agent_id")),
            emptyToNull(rs.getString("session_id")), emptyToNull(rs.getString("message_id")),
            emptyToNull(rs.getString("task_id")), emptyToNull(rs.getString("run_kind")),
            CompanyMcpConfirmation.Status.valueOf(rs.getString("status")), emptyToNull(rs.getString("decided_by")),
            rs.getObject("decided_at") == null ? null : PgTime.instant(rs, "decided_at"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "expires_at"));

    @Override
    public void save(CompanyMcpConfirmation c) {
        jdbc.update("""
                INSERT INTO company_mcp_confirmation (company_id, id, system_id, operation_id, tool, risk, scope_key,
                  args_hash, params_digest, requester, agent_id, session_id, message_id, task_id, run_kind, status,
                  decided_by, decided_at, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET status = EXCLUDED.status, decided_by = EXCLUDED.decided_by,
                  decided_at = EXCLUDED.decided_at, expires_at = EXCLUDED.expires_at
                """,
                TenantSchema.company(), c.id(), c.systemId(), c.operationId(), c.tool(), c.risk(), c.scopeKey(),
                c.argsHash(), clip(c.paramsDigest(), 500), c.requester(), c.agentId(), c.sessionId(), c.messageId(),
                c.taskId(), c.runKind(), c.status().name(), c.decidedBy(),
                c.decidedAt() == null ? null : PgTime.ts(c.decidedAt()), PgTime.ts(c.createdAt()),
                PgTime.ts(c.expiresAt()));
    }

    @Override
    public Optional<CompanyMcpConfirmation> find(String id) {
        return jdbc.query("SELECT * FROM company_mcp_confirmation WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<CompanyMcpConfirmation> findLatest(String scopeKey, String operationId, String argsHash,
                                                       String requester) {
        return jdbc.query("""
                SELECT * FROM company_mcp_confirmation WHERE company_id = ? AND scope_key = ? AND operation_id = ?
                  AND args_hash = ? AND requester = ? ORDER BY created_at DESC, id DESC LIMIT 1
                """, mapper, TenantSchema.company(), scopeKey, operationId, argsHash, requester).stream().findFirst();
    }

    @Override
    public List<CompanyMcpConfirmation> pending(String requester, String agentId, String taskId, Instant now, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM company_mcp_confirmation WHERE company_id = ?"
                + " AND requester = ? AND status = 'PENDING' AND expires_at > ?");
        List<Object> args = new ArrayList<>();
        args.add(TenantSchema.company());
        args.add(requester);
        args.add(PgTime.ts(now));
        if (agentId != null && !agentId.isBlank()) {
            sql.append(" AND agent_id = ?");
            args.add(agentId);
        }
        if (taskId != null && !taskId.isBlank()) {
            sql.append(" AND task_id = ?");
            args.add(taskId);
        }
        sql.append(" ORDER BY created_at, id LIMIT ?");
        args.add(Math.max(1, Math.min(limit, 100)));
        return jdbc.query(sql.toString(), mapper, args.toArray());
    }

    @Override
    public boolean decide(String id, CompanyMcpConfirmation.Status status, String decidedBy, Instant decidedAt,
                          Instant expiresAt) {
        return jdbc.update("""
                UPDATE company_mcp_confirmation SET status = ?, decided_by = ?, decided_at = ?, expires_at = ?
                WHERE company_id = ? AND id = ? AND status = 'PENDING'
                """, status.name(), decidedBy, decidedAt == null ? null : PgTime.ts(decidedAt),
                PgTime.ts(expiresAt), TenantSchema.company(), id) > 0;
    }

    private static String emptyToNull(String v) {
        return v == null || v.isEmpty() ? null : v;
    }

    private static String clip(String v, int max) {
        if (v == null) {
            return null;
        }
        return v.length() <= max ? v : v.substring(0, max);
    }
}
