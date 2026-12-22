package com.superagent.storage.jdbc;

import com.superagent.core.sandbox.Sandbox;
import com.superagent.core.sandbox.SandboxStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistent sandboxes (personal and project), one per owner in the current company. */
public class PgSandboxStore implements SandboxStore {

    private final JdbcTemplate jdbc;

    public PgSandboxStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Sandbox> mapper = (rs, n) -> new Sandbox(
            rs.getString("id"), rs.getString("kind"), rs.getString("owner_id"), rs.getString("volume_key"),
            emptyToNull(rs.getString("worker_id")),
            emptyToNull(rs.getString("isolation")), rs.getString("status"),
            emptyToNull(rs.getString("container_ref")), emptyToNull(rs.getString("volume_ref")),
            PgTime.instant(rs, "last_used_at"), PgTime.instant(rs, "last_started_at"),
            PgTime.instant(rs, "stopped_at"), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    @Override
    public List<Sandbox> list() {
        return jdbc.query("SELECT * FROM sandbox WHERE company_id = ? ORDER BY created_at, id", mapper,
                TenantSchema.company());
    }

    @Override
    public List<Sandbox> listByWorker(String workerId) {
        return jdbc.query("SELECT * FROM sandbox WHERE company_id = ? AND worker_id = ?", mapper,
                TenantSchema.company(), workerId);
    }

    @Override
    public Optional<Sandbox> find(String id) {
        return jdbc.query("SELECT * FROM sandbox WHERE company_id = ? AND id = ?", mapper, TenantSchema.company(), id)
                .stream().findFirst();
    }

    @Override
    public Optional<Sandbox> findFor(String kind, String ownerId) {
        return jdbc.query("SELECT * FROM sandbox WHERE company_id = ? AND kind = ? AND owner_id = ?", mapper,
                TenantSchema.company(), kind, ownerId).stream().findFirst();
    }

    @Override
    public void save(Sandbox s) {
        Instant now = Instant.now();
        Instant created = s.createdAt() == null ? now : s.createdAt();
        Instant updated = s.updatedAt() == null ? now : s.updatedAt();
        jdbc.update("""
                INSERT INTO sandbox (company_id, id, kind, owner_id, volume_key, worker_id, isolation, status,
                  container_ref, volume_ref, last_used_at, last_started_at, stopped_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET kind = EXCLUDED.kind, owner_id = EXCLUDED.owner_id,
                  volume_key = EXCLUDED.volume_key,
                  worker_id = EXCLUDED.worker_id, isolation = EXCLUDED.isolation, status = EXCLUDED.status,
                  container_ref = EXCLUDED.container_ref, volume_ref = EXCLUDED.volume_ref,
                  last_used_at = EXCLUDED.last_used_at, last_started_at = EXCLUDED.last_started_at,
                  stopped_at = EXCLUDED.stopped_at, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), s.id(), s.kind(), s.ownerId(), s.key(), s.workerId(), s.isolation(), s.status(),
                s.containerRef(), s.volumeRef(), PgTime.ts(s.lastUsedAt()), PgTime.ts(s.lastStartedAt()),
                PgTime.ts(s.stoppedAt()), PgTime.ts(created), PgTime.ts(updated));
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM sandbox WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private static String emptyToNull(String v) {
        return v == null || v.isEmpty() ? null : v;
    }
}
