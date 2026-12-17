package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskTurnRun;
import com.superagent.core.task.TaskTurnRunStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Optional;

/** A task's turn running on a Worker ({@code task_turn_run}): one row per task while its turn runs. */
public class JdbcTaskTurnRunStore implements TaskTurnRunStore {


    private static final RowMapper<TaskTurnRun> ROW = (rs, i) -> new TaskTurnRun(rs.getString("task_id"),
            rs.getString("message_id"), rs.getString("run_key"), rs.getString("worker"), rs.getString("step"),
            rs.getString("session_id"), rs.getString("mcp_hash"), rs.getString("gateway_hash"),
            PgTime.instant(rs, "started_at"));

    private final JdbcTemplate jdbc;

    public JdbcTaskTurnRunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(TaskTurnRun r) {
        jdbc.update("INSERT INTO task_turn_run (company_id, task_id, message_id, run_key, worker, step, session_id, mcp_hash, "
                        + "gateway_hash, started_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, task_id) "
                        + "DO UPDATE SET message_id = EXCLUDED.message_id, run_key = EXCLUDED.run_key, "
                        + "worker = EXCLUDED.worker, step = EXCLUDED.step, session_id = EXCLUDED.session_id, "
                        + "mcp_hash = EXCLUDED.mcp_hash, gateway_hash = EXCLUDED.gateway_hash, "
                        + "started_at = EXCLUDED.started_at",
                TenantSchema.company(), r.taskId(), r.messageId(), r.runKey(), r.worker(), r.step(), r.sessionId(),
                r.mcpTokenHash(), r.gatewayTokenHash(), PgTime.ts(r.startedAt()));
    }

    @Override
    public Optional<TaskTurnRun> find(String taskId) {
        return jdbc.query("SELECT * FROM task_turn_run WHERE company_id = ? AND task_id = ?", ROW,
                TenantSchema.company(), taskId).stream().findFirst();
    }

    @Override
    public Optional<TaskTurnRun> findByKey(String runKey) {
        return jdbc.query("SELECT * FROM task_turn_run WHERE company_id = ? AND run_key = ?", ROW,
                TenantSchema.company(), runKey).stream().findFirst();
    }

    @Override
    public void delete(String taskId) {
        jdbc.update("DELETE FROM task_turn_run WHERE company_id = ? AND task_id = ?", TenantSchema.company(), taskId);
    }
}
