package com.superagent.storage.jdbc;

import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.audit.AuditQuery;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The company's audit trail ({@code audit_event}). */
public class PgAuditEventStore implements AuditEventStore {

    private static final int MAX_SIZE = 200;

    private static final String COLUMNS = "id, actor, actor_name, actor_type, action, target_type, target_id, "
            + "target_name, result, ip, user_agent, detail, created_at, agent_id";

    private final JdbcTemplate jdbc;

    public PgAuditEventStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(AuditEvent e) {
        jdbc.update("INSERT INTO audit_event (company_id, " + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), e.id(), e.actor(), e.actorName(), e.actorType(), e.action(), e.targetType(),
                e.targetId(), e.targetName(), e.result(), e.ip(), clip(e.userAgent(), 512), e.detail(), time(e.createdAt()),
                clip(e.agentId(), 64));
    }

    @Override
    public AuditPage query(AuditQuery q) {
        List<Object> args = new ArrayList<>();
        String where = where(q, args);
        int size = Math.min(Math.max(1, q.size()), MAX_SIZE);
        int page = Math.max(1, q.page());
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM audit_event" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) (page - 1) * size);
        List<AuditEvent> items = jdbc.query("SELECT " + COLUMNS + " FROM audit_event" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, n) -> event(rs), pageArgs.toArray());
        return new AuditPage(items, total == null ? 0 : total, page, size);
    }

    @Override
    public List<AuditEvent> export(AuditQuery q, int limit) {
        List<Object> args = new ArrayList<>();
        String where = where(q, args);
        args.add(Math.max(1, limit));
        return jdbc.query("SELECT " + COLUMNS + " FROM audit_event" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT ?",
                (rs, n) -> event(rs), args.toArray());
    }

    @Override
    public int deleteBefore(Instant cutoff) {
        if (cutoff == null) {
            return 0; // never everything by accident
        }
        return jdbc.update("DELETE FROM audit_event WHERE company_id = ? AND created_at < ?",
                TenantSchema.company(), time(cutoff));
    }

    private String where(AuditQuery q, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE company_id = ?");
        args.add(TenantSchema.company());
        if (q.actions() != null && !q.actions().isEmpty()) {
            where.append(" AND action IN (").append("?,".repeat(q.actions().size()), 0, q.actions().size() * 2 - 1).append(")");
            args.addAll(q.actions());
        }
        if (q.actor() != null && !q.actor().isBlank()) {
            where.append(" AND (actor = ? OR actor_name ILIKE ?)"); // case-insensitive, as people type names
            args.add(q.actor().strip());
            args.add("%" + q.actor().strip() + "%");
        }
        if (q.from() != null) {
            where.append(" AND created_at >= ?");
            args.add(time(q.from()));
        }
        if (q.to() != null) {
            where.append(" AND created_at < ?");
            args.add(time(q.to()));
        }
        return where.toString();
    }

    private static AuditEvent event(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AuditEvent(
                rs.getString("id"), rs.getString("actor"), rs.getString("actor_name"),
                rs.getString("actor_type"), rs.getString("action"), rs.getString("target_type"),
                rs.getString("target_id"), rs.getString("target_name"), rs.getString("result"),
                rs.getString("ip"), rs.getString("user_agent"), rs.getString("detail"),
                PgTime.instant(rs, "created_at"), rs.getString("agent_id"));
    }

    private static java.sql.Timestamp time(Instant i) {
        return PgTime.ts(i == null ? Instant.now() : i);
    }

    private static String clip(String v, int max) {
        return v == null || v.length() <= max ? v : v.substring(0, max);
    }
}
