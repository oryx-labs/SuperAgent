package com.superagent.storage.jdbc;

import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

/** The audit trail of memory changes ({@code memory_event}). */
public class PgMemoryEventStore implements MemoryEventStore {

    private final JdbcTemplate jdbc;

    public PgMemoryEventStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<MemoryEvent> mapper = (rs, n) -> new MemoryEvent(
            rs.getString("id"),
            MemoryScope.valueOf(rs.getString("scope")),
            rs.getString("scope_id"),
            rs.getString("fact_id"),
            MemoryEvent.Action.valueOf(rs.getString("action")),
            rs.getString("before_text"),
            rs.getString("after_text"),
            rs.getString("actor"),
            rs.getString("reason"),
            PgTime.instant(rs, "created_at"));

    @Override
    public void append(MemoryEvent e) {
        jdbc.update("""
                INSERT INTO memory_event (company_id, id, scope, scope_id, fact_id, action, before_text, after_text,
                  actor, reason, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, TenantSchema.company(), e.id(), e.scope().name(), e.scopeId(), nn(e.factId()), e.action().name(),
                nn(e.beforeText()), nn(e.afterText()), e.actor(), nn(e.reason()), PgTime.ts(e.createdAt()));
    }

    @Override
    public List<MemoryEvent> recent(MemoryScope scope, String scopeId, int limit) {
        return jdbc.query("SELECT * FROM memory_event WHERE company_id = ? AND scope = ? AND scope_id = ?"
                + " ORDER BY created_at DESC LIMIT ?", mapper, TenantSchema.company(), scope.name(), scopeId, limit);
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }
}
