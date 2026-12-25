package com.superagent.storage.jdbc;

import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemoryScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Memory facts ({@code memory_fact}) for every scope. Text search here is the fallback for a deployment without the
 * knowledge module: every word first, else any word with the ones matching more words first.
 */
public class PgMemoryFactStore implements MemoryFactStore {

    private final JdbcTemplate jdbc;

    public PgMemoryFactStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<MemoryFact> mapper = (rs, n) -> new MemoryFact(
            rs.getString("id"),
            MemoryScope.valueOf(rs.getString("scope")),
            rs.getString("scope_id"),
            rs.getString("category"),
            rs.getString("text"),
            MemoryFact.Status.valueOf(rs.getString("status")),
            rs.getString("source_ref"),
            rs.getDouble("confidence"),
            rs.getBoolean("pinned"),
            rs.getString("created_by"),
            rs.getString("updated_by"),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"),
            PgTime.instant(rs, "last_used_at"),
            rs.getInt("use_count"),
            MemoryFact.Visibility.valueOf(rs.getString("visibility")),
            rs.getString("visible_to"),
            PgTime.instant(rs, "deleted_at"),
            rs.getString("deleted_by"),
            rs.getString("delete_reason"));

    @Override
    public Optional<MemoryFact> find(String id) {
        return jdbc.query("SELECT * FROM memory_fact WHERE company_id = ? AND id = ? AND deleted_at IS NULL", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public List<MemoryFact> list(MemoryScope scope, String scopeId, boolean activeOnly) {
        String sql = "SELECT * FROM memory_fact WHERE company_id = ? AND scope = ? AND scope_id = ?"
                + " AND deleted_at IS NULL"
                + (activeOnly ? " AND status = 'ACTIVE'" : "")
                + " ORDER BY updated_at DESC, id";
        return jdbc.query(sql, mapper, TenantSchema.company(), scope.name(), scopeId);
    }

    @Override
    public List<MemoryFact> listAll(MemoryScope scope, int limit) {
        return jdbc.query("SELECT * FROM memory_fact WHERE company_id = ? AND scope = ? AND status = 'ACTIVE'"
                + " AND deleted_at IS NULL ORDER BY updated_at DESC LIMIT ?", mapper, TenantSchema.company(),
                scope.name(), limit);
    }

    @Override
    public MemoryFact save(MemoryFact f) {
        jdbc.update("""
                INSERT INTO memory_fact (company_id, id, scope, scope_id, category, text, status, source_ref,
                  confidence, pinned, created_by, updated_by, created_at, updated_at, last_used_at, use_count,
                  visibility, visible_to, deleted_at, deleted_by, delete_reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET scope = EXCLUDED.scope, scope_id = EXCLUDED.scope_id,
                  category = EXCLUDED.category, text = EXCLUDED.text, status = EXCLUDED.status,
                  source_ref = EXCLUDED.source_ref, confidence = EXCLUDED.confidence, pinned = EXCLUDED.pinned,
                  updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at,
                  last_used_at = EXCLUDED.last_used_at, use_count = EXCLUDED.use_count,
                  visibility = EXCLUDED.visibility, visible_to = EXCLUDED.visible_to,
                  deleted_at = EXCLUDED.deleted_at, deleted_by = EXCLUDED.deleted_by,
                  delete_reason = EXCLUDED.delete_reason
                """, TenantSchema.company(), f.id(), f.scope().name(), f.scopeId(), f.category(), f.text(),
                f.status().name(), nn(f.sourceRef()), f.confidence(), f.pinned(), f.createdBy(), nn(f.updatedBy()),
                PgTime.ts(f.createdAt()), PgTime.ts(f.updatedAt()), PgTime.ts(f.lastUsedAt()), f.useCount(),
                f.visibility().name(), nn(f.visibleTo()),
                PgTime.ts(f.deletedAt()), f.deletedBy(), f.deleteReason());
        return f;
    }

    @Override
    public void softDelete(String id, String by, String reason, Instant at) {
        jdbc.update("UPDATE memory_fact SET deleted_at = ?, deleted_by = ?, delete_reason = ?"
                        + " WHERE company_id = ? AND id = ? AND deleted_at IS NULL",
                PgTime.ts(at), by, reason, TenantSchema.company(), id);
    }

    @Override
    public int countActive(MemoryScope scope, String scopeId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM memory_fact WHERE company_id = ? AND scope = ?"
                + " AND scope_id = ? AND status = 'ACTIVE' AND deleted_at IS NULL", Integer.class,
                TenantSchema.company(), scope.name(), scopeId);
        return n == null ? 0 : n;
    }

    @Override
    public List<MemoryFact> search(MemoryScope scope, String scopeId, String query, int limit) {
        List<String> words = words(query);
        if (words.isEmpty()) {
            return List.of();
        }
        // All words first; otherwise any word, the fact matching more words first.
        List<MemoryFact> hits = jdbc.query("SELECT * FROM memory_fact WHERE company_id = ? AND scope = ?"
                        + " AND scope_id = ? AND status = 'ACTIVE' AND deleted_at IS NULL AND " + clause(words, "AND")
                        + " ORDER BY updated_at DESC LIMIT ?",
                mapper, params(scope, scopeId, words, null, limit));
        if (!hits.isEmpty() || words.size() == 1) {
            return hits;
        }
        return jdbc.query("SELECT * FROM memory_fact WHERE company_id = ? AND scope = ? AND scope_id = ?"
                        + " AND status = 'ACTIVE' AND deleted_at IS NULL AND (" + clause(words, "OR") + ")"
                        + " ORDER BY (" + score(words) + ") DESC, updated_at DESC LIMIT ?",
                mapper, params(scope, scopeId, words, words, limit));
    }

    @Override
    public List<MemoryFact> stale(MemoryScope scope, Instant before, int limit) {
        return jdbc.query("SELECT * FROM memory_fact WHERE company_id = ? AND scope = ? AND updated_at < ?"
                + " AND deleted_at IS NULL ORDER BY updated_at LIMIT ?", mapper, TenantSchema.company(), scope.name(),
                PgTime.ts(before), limit);
    }

    @Override
    public List<MemoryFact> inactiveBefore(Instant before, int limit) {
        return jdbc.query("SELECT * FROM memory_fact WHERE company_id = ? AND status <> 'ACTIVE' AND updated_at < ?"
                + " AND deleted_at IS NULL ORDER BY updated_at LIMIT ?", mapper, TenantSchema.company(),
                PgTime.ts(before), limit);
    }

    @Override
    public void used(String id, Instant at) {
        jdbc.update("UPDATE memory_fact SET use_count = use_count + 1, last_used_at = ?"
                + " WHERE company_id = ? AND id = ? AND deleted_at IS NULL",
                PgTime.ts(at), TenantSchema.company(), id);
    }

    @Override
    public List<MemoryFact> listIncludingDeleted(MemoryScope scope, String scopeId) {
        return jdbc.query("SELECT * FROM memory_fact WHERE company_id = ? AND scope = ? AND scope_id = ?"
                + " ORDER BY updated_at DESC, id", mapper, TenantSchema.company(), scope.name(), scopeId);
    }

    private static String clause(List<String> words, String joiner) {
        return String.join(" " + joiner + " ", words.stream().map(w -> "text ILIKE ?").toList());
    }

    private static String score(List<String> words) {
        return String.join(" + ", words.stream().map(w -> "(CASE WHEN text ILIKE ? THEN 1 ELSE 0 END)").toList());
    }

    /** company, scope, scope_id, the clause's patterns, then {@code again}'s patterns, then the limit. */
    private static Object[] params(MemoryScope scope, String scopeId, List<String> words, List<String> again, int limit) {
        List<Object> params = new ArrayList<>();
        params.add(TenantSchema.company());
        params.add(scope.name());
        params.add(scopeId);
        patterns(words).forEach(params::add);
        if (again != null) {
            patterns(again).forEach(params::add);
        }
        params.add(limit);
        return params.toArray();
    }

    private static List<String> patterns(List<String> words) {
        return words.stream().map(w -> "%" + w + "%").toList();
    }

    private static List<String> words(String query) {
        if (query == null) {
            return List.of();
        }
        return java.util.Arrays.stream(query.strip().split("\\s+")).filter(w -> !w.isBlank()).limit(8).toList();
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }
}
