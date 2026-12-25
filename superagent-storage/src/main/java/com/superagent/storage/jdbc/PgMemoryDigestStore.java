package com.superagent.storage.jdbc;

import com.superagent.core.memory.MemoryDigest;
import com.superagent.core.memory.MemoryDigestStore;
import com.superagent.core.memory.MemoryScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

/** The L1 digests of one scope's conversations ({@code memory_digest}). */
public class PgMemoryDigestStore implements MemoryDigestStore {

    private final JdbcTemplate jdbc;

    public PgMemoryDigestStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<MemoryDigest> mapper = (rs, n) -> new MemoryDigest(
            rs.getString("id"),
            MemoryScope.valueOf(rs.getString("scope")),
            rs.getString("scope_id"),
            PgTime.instant(rs, "from_at"),
            PgTime.instant(rs, "to_at"),
            rs.getString("from_message_id"),
            rs.getString("to_message_id"),
            rs.getInt("message_count"),
            rs.getString("digest_text"),
            MemoryDigest.Status.valueOf(rs.getString("status")),
            PgTime.instant(rs, "created_at"));

    @Override
    public MemoryDigest save(MemoryDigest d) {
        jdbc.update("""
                INSERT INTO memory_digest (company_id, id, scope, scope_id, from_at, to_at, from_message_id,
                  to_message_id, message_count, digest_text, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET digest_text = EXCLUDED.digest_text,
                  status = EXCLUDED.status, deleted_at = NULL, deleted_by = NULL, delete_reason = NULL
                """, TenantSchema.company(), d.id(), d.scope().name(), d.scopeId(), PgTime.ts(d.fromAt()),
                PgTime.ts(d.toAt()), d.fromMessageId(), d.toMessageId(), d.messageCount(), d.digestText(),
                d.status().name(), PgTime.ts(d.createdAt()));
        return d;
    }

    @Override
    public List<MemoryDigest> list(MemoryScope scope, String scopeId, int limit) {
        return jdbc.query("SELECT * FROM memory_digest WHERE company_id = ? AND scope = ? AND scope_id = ?"
                + " AND deleted_at IS NULL ORDER BY to_at DESC, created_at DESC LIMIT ?", mapper, TenantSchema.company(),
                scope.name(), scopeId, limit);
    }

    @Override
    public List<MemoryDigest> pendingMerge(MemoryScope scope, String scopeId) {
        return jdbc.query("SELECT * FROM memory_digest WHERE company_id = ? AND scope = ? AND scope_id = ?"
                + " AND status = ? AND deleted_at IS NULL ORDER BY from_at ASC, created_at ASC", mapper,
                TenantSchema.company(), scope.name(), scopeId, MemoryDigest.Status.PENDING_MERGE.name());
    }

    @Override
    public void markProduced(MemoryScope scope, String scopeId, List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String placeholders = String.join(", ", Collections.nCopies(ids.size(), "?"));
        Object[] args = new Object[ids.size() + 4];
        args[0] = MemoryDigest.Status.PRODUCED.name();
        args[1] = TenantSchema.company();
        args[2] = scope.name();
        args[3] = scopeId;
        for (int i = 0; i < ids.size(); i++) {
            args[i + 4] = ids.get(i);
        }
        jdbc.update("UPDATE memory_digest SET status = ? WHERE company_id = ? AND scope = ? AND scope_id = ?"
                + " AND deleted_at IS NULL AND id IN (" + placeholders + ")", args);
    }

    @Override
    public void softDeleteAll(MemoryScope scope, String scopeId, String by, String reason, Instant at) {
        jdbc.update("UPDATE memory_digest SET deleted_at = ?, deleted_by = ?, delete_reason = ?"
                        + " WHERE company_id = ? AND scope = ? AND scope_id = ? AND deleted_at IS NULL",
                PgTime.ts(at), by, reason, TenantSchema.company(), scope.name(), scopeId);
    }
}
