package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskRunState;
import com.superagent.core.task.TaskRunStateStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Optional;

/**
 * Where a task's run stands between attempts ({@code task_run_state}): the CLI session it continues, how many attempts
 * and failures so far, and whether a restart interrupted it (so it resumes on the next start).
 */
public class PgTaskRunStateStore implements TaskRunStateStore {

    private final JdbcTemplate jdbc;

    public PgTaskRunStateStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<TaskRunState> mapper = (rs, n) -> new TaskRunState(
            rs.getString("task_id"),
            emptyToNull(rs.getString("agent_session_id")),
            rs.getInt("failure_count"),
            rs.getInt("attempt_count"),
            PgTime.instant(rs, "updated_at"),
            rs.getBoolean("interrupted"));

    @Override
    public Optional<TaskRunState> find(String taskId) {
        return jdbc.query("SELECT * FROM task_run_state WHERE company_id = ? AND task_id = ?", mapper,
                TenantSchema.company(), taskId).stream().findFirst();
    }

    @Override
    public TaskRunState save(TaskRunState s) {
        jdbc.update("""
                INSERT INTO task_run_state (company_id, task_id, agent_session_id, failure_count, attempt_count,
                  updated_at, interrupted) VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, task_id) DO UPDATE SET agent_session_id = EXCLUDED.agent_session_id,
                  failure_count = EXCLUDED.failure_count, attempt_count = EXCLUDED.attempt_count,
                  updated_at = EXCLUDED.updated_at, interrupted = EXCLUDED.interrupted
                """, TenantSchema.company(), s.taskId(), nn(s.agentSessionId()), s.failureCount(), s.attemptCount(),
                PgTime.ts(s.updatedAt()), s.interruptedByRestart());
        return s;
    }

    @Override
    public void delete(String taskId) {
        jdbc.update("DELETE FROM task_run_state WHERE company_id = ? AND task_id = ?", TenantSchema.company(), taskId);
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
