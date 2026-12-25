package com.superagent.storage.jdbc;

import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionQuery;
import com.superagent.core.security.AgentActionStats;
import com.superagent.core.security.AgentActionStore;
import com.superagent.core.security.AgentActionSystemCount;
import com.superagent.core.security.AgentActionToolCount;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Agent actions on PostgreSQL (table made by Flyway; every query is scoped to the current company). */
public class PgAgentActionStore implements AgentActionStore {

    private final JdbcTemplate jdbc;

    public PgAgentActionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String COLUMNS = "id, at, user_id, agent_id, run_kind, session_id, task_id, run_id, system, "
            + "tool, access, target, outcome, reason, credential";

    private final RowMapper<AgentAction> mapper = (rs, n) -> new AgentAction(
            rs.getString("id"), PgTime.instant(rs, "at"), rs.getString("user_id"), rs.getString("agent_id"),
            rs.getString("run_kind"), rs.getString("session_id"), rs.getString("task_id"), rs.getString("run_id"),
            rs.getString("system"), rs.getString("tool"), rs.getString("access"), rs.getString("target"),
            rs.getString("outcome"), rs.getString("reason"), rs.getString("credential"));

    @Override
    public void append(AgentAction a) {
        jdbc.update("INSERT INTO agent_action (company_id, " + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), a.id(), PgTime.ts(a.at() == null ? Instant.now() : a.at()), a.userId(),
                a.agentId(), a.runKind(), clip(a.sessionId(), 128), a.taskId(), a.runId(), clip(a.system(), 64),
                clip(a.tool(), 128), a.access() == null ? AgentAction.WRITE : a.access(), clip(a.target(), 255),
                a.outcome(), clip(a.reason(), 500), a.credential());
    }

    @Override
    public List<AgentAction> query(AgentActionQuery q) {
        List<Object> args = new ArrayList<>();
        String where = where(q, args);
        args.add(q.size());
        args.add((long) (q.page() - 1) * q.size());
        return jdbc.query("SELECT " + COLUMNS + " FROM agent_action" + where
                + " ORDER BY at DESC, id DESC LIMIT ? OFFSET ?", mapper, args.toArray());
    }

    @Override
    public long count(AgentActionQuery q) {
        List<Object> args = new ArrayList<>();
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM agent_action" + where(q, args), Long.class, args.toArray());
        return n == null ? 0 : n;
    }

    @Override
    public List<AgentActionStats> stats(Instant from, Instant to, String user, String agentId) {
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company(), PgTime.ts(from), PgTime.ts(to)));
        String where = " WHERE company_id = ? AND at >= ? AND at < ?" + opt("user_id", user, args)
                + opt("agent_id", agentId, args);
        return jdbc.query("SELECT agent_id, user_id, COUNT(*) AS total, "
                + "COALESCE(SUM(CASE WHEN access = 'write' THEN 1 ELSE 0 END), 0) AS writes, "
                + "COALESCE(SUM(CASE WHEN access = 'read' THEN 1 ELSE 0 END), 0) AS reads, "
                + "COALESCE(SUM(CASE WHEN outcome IN ('blocked', 'denied') THEN 1 ELSE 0 END), 0) AS blocked, "
                + "COALESCE(SUM(CASE WHEN outcome = 'failed' THEN 1 ELSE 0 END), 0) AS failed, "
                + "COALESCE(SUM(CASE WHEN outcome = 'confirmed' THEN 1 ELSE 0 END), 0) AS confirmed, "
                + "MAX(at) AS last_at FROM agent_action" + where + " GROUP BY agent_id, user_id",
                (rs, n) -> new AgentActionStats(rs.getString("agent_id"), rs.getString("user_id"), rs.getInt("total"),
                        rs.getInt("writes"), rs.getInt("reads"), rs.getInt("blocked"), rs.getInt("failed"),
                        rs.getInt("confirmed"), PgTime.instant(rs, "last_at")), args.toArray());
    }

    @Override
    public List<AgentActionToolCount> toolCounts(Instant from, Instant to, Set<String> outcomes, String user,
                                                 String agentId) {
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company(), PgTime.ts(from), PgTime.ts(to)));
        StringBuilder where = new StringBuilder(" WHERE company_id = ? AND at >= ? AND at < ?")
                .append(opt("user_id", user, args)).append(opt("agent_id", agentId, args));
        if (outcomes != null && !outcomes.isEmpty()) {
            where.append(" AND outcome IN (").append("?,".repeat(outcomes.size()), 0, outcomes.size() * 2 - 1).append(")");
            args.addAll(outcomes);
        }
        return jdbc.query("SELECT agent_id, system, tool, outcome, reason, COUNT(*) AS n, MAX(at) AS last_at "
                + "FROM agent_action" + where + " GROUP BY agent_id, system, tool, outcome, reason ORDER BY n DESC",
                (rs, n) -> new AgentActionToolCount(rs.getString("agent_id"), rs.getString("system"),
                        rs.getString("tool"), rs.getString("outcome"), rs.getString("reason"), rs.getInt("n"),
                        PgTime.instant(rs, "last_at")), args.toArray());
    }

    @Override
    public List<AgentActionSystemCount> systemCounts(Instant from, Instant to, String user, String agentId) {
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company(), PgTime.ts(from), PgTime.ts(to)));
        String where = " WHERE company_id = ? AND at >= ? AND at < ?" + opt("user_id", user, args)
                + opt("agent_id", agentId, args);
        return jdbc.query("SELECT system, access, outcome, COUNT(*) AS n FROM agent_action" + where
                        + " GROUP BY system, access, outcome",
                (rs, n) -> new AgentActionSystemCount(rs.getString("system"), rs.getString("access"),
                        rs.getString("outcome"), rs.getInt("n")), args.toArray());
    }

    @Override
    public int deleteBefore(Instant cutoff) {
        if (cutoff == null) {
            return 0; // never everything by accident
        }
        return jdbc.update("DELETE FROM agent_action WHERE company_id = ? AND at < ?", TenantSchema.company(),
                PgTime.ts(cutoff));
    }

    private static String where(AgentActionQuery q, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE company_id = ?");
        args.add(TenantSchema.company());
        if (q.from() != null) {
            where.append(" AND at >= ?");
            args.add(PgTime.ts(q.from()));
        }
        if (q.to() != null) {
            where.append(" AND at < ?");
            args.add(PgTime.ts(q.to()));
        }
        where.append(opt("user_id", q.user(), args)).append(opt("agent_id", q.agentId(), args))
                .append(opt("system", q.system(), args)).append(opt("outcome", q.outcome(), args))
                .append(opt("access", q.access(), args)).append(opt("tool", q.tool(), args));
        return where.toString();
    }

    private static String opt(String column, String value, List<Object> args) {
        if (value == null || value.isBlank()) {
            return "";
        }
        args.add(value);
        return " AND " + column + " = ?";
    }

    private static String clip(String v, int max) {
        if (v == null) {
            return null;
        }
        return v.length() <= max ? v : v.substring(0, max);
    }
}
