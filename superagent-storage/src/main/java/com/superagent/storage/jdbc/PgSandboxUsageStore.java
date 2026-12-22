package com.superagent.storage.jdbc;

import com.superagent.core.sandbox.SandboxUsage;
import com.superagent.core.sandbox.SandboxUsageStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Daily sandbox usage (running seconds and disk) per company. */
public class PgSandboxUsageStore implements SandboxUsageStore {

    private final JdbcTemplate jdbc;

    public PgSandboxUsageStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<SandboxUsage> mapper = (rs, n) -> new SandboxUsage(
            rs.getString("sandbox_id"), rs.getObject("day", LocalDate.class), rs.getLong("running_seconds"),
            rs.getLong("disk_mb"), PgTime.instant(rs, "updated_at"));

    @Override
    public void add(String sandboxId, LocalDate day, long runningSeconds, long diskMb, Instant at) {
        jdbc.update("""
                INSERT INTO sandbox_usage (company_id, sandbox_id, day, running_seconds, disk_mb, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, sandbox_id, day) DO UPDATE SET
                  running_seconds = sandbox_usage.running_seconds + EXCLUDED.running_seconds,
                  disk_mb = GREATEST(sandbox_usage.disk_mb, EXCLUDED.disk_mb),
                  updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), sandboxId, java.sql.Date.valueOf(day), Math.max(0, runningSeconds),
                Math.max(0, diskMb), PgTime.ts(at == null ? Instant.now() : at));
    }

    @Override
    public List<SandboxUsage> list(String sandboxId) {
        return jdbc.query("SELECT * FROM sandbox_usage WHERE company_id = ? AND sandbox_id = ? ORDER BY day", mapper,
                TenantSchema.company(), sandboxId);
    }

    @Override
    public List<SandboxUsage> listByDay(LocalDate day) {
        return jdbc.query("SELECT * FROM sandbox_usage WHERE company_id = ? AND day = ?", mapper,
                TenantSchema.company(), java.sql.Date.valueOf(day));
    }
}
