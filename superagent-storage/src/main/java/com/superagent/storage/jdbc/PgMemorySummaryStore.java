package com.superagent.storage.jdbc;

import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySummary;
import com.superagent.core.memory.MemorySummaryStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Optional;

/** One summary per scope ({@code memory_summary}). */
public class PgMemorySummaryStore implements MemorySummaryStore {

    private final JdbcTemplate jdbc;

    public PgMemorySummaryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<MemorySummary> mapper = (rs, n) -> new MemorySummary(
            MemoryScope.valueOf(rs.getString("scope")), rs.getString("scope_id"), rs.getString("text"),
            PgTime.instant(rs, "updated_at"));

    @Override
    public Optional<MemorySummary> find(MemoryScope scope, String scopeId) {
        return jdbc.query("SELECT * FROM memory_summary WHERE company_id = ? AND scope = ? AND scope_id = ?"
                + " AND deleted_at IS NULL", mapper, TenantSchema.company(), scope.name(), scopeId).stream().findFirst();
    }

    @Override
    public MemorySummary save(MemorySummary s) {
        jdbc.update("""
                INSERT INTO memory_summary (company_id, scope, scope_id, text, updated_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (company_id, scope, scope_id) DO UPDATE SET text = EXCLUDED.text,
                  updated_at = EXCLUDED.updated_at, deleted_at = NULL, deleted_by = NULL, delete_reason = NULL
                """, TenantSchema.company(), s.scope().name(), s.scopeId(), s.text(), PgTime.ts(s.updatedAt()));
        return s;
    }

    @Override
    public void softDelete(MemoryScope scope, String scopeId, String by, String reason, Instant at) {
        jdbc.update("UPDATE memory_summary SET deleted_at = ?, deleted_by = ?, delete_reason = ?"
                        + " WHERE company_id = ? AND scope = ? AND scope_id = ? AND deleted_at IS NULL",
                PgTime.ts(at), by, reason, TenantSchema.company(), scope.name(), scopeId);
    }
}
