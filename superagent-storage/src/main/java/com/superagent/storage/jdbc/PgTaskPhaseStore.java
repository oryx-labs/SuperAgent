package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskPhaseStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Optional;

/**
 * A task's phases as JSON ({@code task_phase}, one row per task), and the per-file diffs of its last run, kept apart
 * from the phases so reading the phases does not carry them.
 */
public class PgTaskPhaseStore implements TaskPhaseStore {

    private final JdbcTemplate jdbc;

    public PgTaskPhaseStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<String> findPhasesJson(String taskId) {
        return jdbc.query("SELECT phases_json FROM task_phase WHERE company_id = ? AND task_id = ?",
                (rs, n) -> rs.getString("phases_json"), TenantSchema.company(), taskId).stream().findFirst();
    }

    @Override
    public Optional<String> findDiffsJson(String taskId) {
        return jdbc.query("SELECT diffs_json FROM task_phase WHERE company_id = ? AND task_id = ?",
                (rs, n) -> rs.getString("diffs_json"), TenantSchema.company(), taskId).stream()
                .filter(java.util.Objects::nonNull).findFirst();
    }

    @Override
    public void save(String taskId, String phasesJson) {
        jdbc.update("""
                INSERT INTO task_phase (company_id, task_id, phases_json, updated_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (company_id, task_id) DO UPDATE
                  SET phases_json = EXCLUDED.phases_json, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), taskId, phasesJson, PgTime.ts(Instant.now()));
    }

    @Override
    public void saveDiffs(String taskId, String diffsJson) {
        if (diffsJson == null) {
            jdbc.update("UPDATE task_phase SET diffs_json = NULL, updated_at = ? WHERE company_id = ? AND task_id = ?",
                    PgTime.ts(Instant.now()), TenantSchema.company(), taskId);
            return;
        }
        jdbc.update("""
                INSERT INTO task_phase (company_id, task_id, phases_json, diffs_json, updated_at)
                VALUES (?, ?, '{}', ?, ?)
                ON CONFLICT (company_id, task_id) DO UPDATE
                  SET diffs_json = EXCLUDED.diffs_json, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), taskId, diffsJson, PgTime.ts(Instant.now()));
    }

    @Override
    public void delete(String taskId) {
        jdbc.update("DELETE FROM task_phase WHERE company_id = ? AND task_id = ?", TenantSchema.company(), taskId);
    }
}
