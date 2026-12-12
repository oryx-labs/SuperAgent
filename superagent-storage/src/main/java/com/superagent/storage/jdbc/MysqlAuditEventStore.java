package com.superagent.storage.jdbc;

import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.audit.AuditQuery;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** The company's audit trail in MySQL. The two per-area log tables it replaces are dropped (no history migrates). */
public class MysqlAuditEventStore implements AuditEventStore {

    private static final int MAX_SIZE = 200;

    private static final String COLUMNS = "id, actor, actor_name, actor_type, action, target_type, target_id, "
            + "target_name, result, ip, user_agent, detail, created_at";

    private final JdbcTemplate jdbc;

    public MysqlAuditEventStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS audit_event (
                  company_id  VARCHAR(64)  NOT NULL,
                  id          VARCHAR(64)  NOT NULL,
                  actor       VARCHAR(190) NOT NULL,
                  actor_name  VARCHAR(190),
                  actor_type  VARCHAR(32)  NOT NULL,
                  action      VARCHAR(64)  NOT NULL,
                  target_type VARCHAR(64),
                  target_id   VARCHAR(190),
                  target_name VARCHAR(190),
                  result      VARCHAR(16)  NOT NULL,
                  ip          VARCHAR(64),
                  user_agent  VARCHAR(512),
                  detail      VARCHAR(1024),
                  created_at  DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id),
                  KEY idx_audit_event_time (company_id, created_at),
                  KEY idx_audit_event_action (company_id, action)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("DROP TABLE IF EXISTS settings_change_log");
        jdbc.execute("DROP TABLE IF EXISTS login_config_log");
    }

    @Override
    public void append(AuditEvent e) {
        jdbc.update("INSERT INTO audit_event (company_id, " + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), e.id(), e.actor(), e.actorName(), e.actorType(), e.action(), e.targetType(),
                e.targetId(), e.targetName(), e.result(), e.ip(), clip(e.userAgent(), 512), e.detail(), time(e.createdAt()));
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
            where.append(" AND (actor = ? OR actor_name LIKE ?)");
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
                instant(rs.getTimestamp("created_at")));
    }

    private static LocalDateTime time(Instant i) {
        return LocalDateTime.ofInstant(i == null ? Instant.now() : i, ZoneOffset.UTC);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toLocalDateTime().toInstant(ZoneOffset.UTC);
    }

    private static String clip(String v, int max) {
        return v == null || v.length() <= max ? v : v.substring(0, max);
    }
}
