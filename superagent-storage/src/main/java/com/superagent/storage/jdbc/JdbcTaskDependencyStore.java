package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskDependency;
import com.superagent.core.task.TaskDependencyStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;

/** Task dependencies ({@code task_dependency}): one row per task and the task it waits for. */
public class JdbcTaskDependencyStore implements TaskDependencyStore {


    private static final String SELECT = "SELECT task_id, depends_on, created_at, notified_at FROM task_dependency";

    private final JdbcTemplate jdbc;

    public JdbcTaskDependencyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(TaskDependency d) {
        jdbc.update("INSERT INTO task_dependency (company_id, task_id, depends_on, created_at, notified_at) VALUES (?, ?, ?, ?, ?)",
                TenantSchema.company(), d.taskId(), d.dependsOn(),
                PgTime.ts(d.createdAt() == null ? Instant.now() : d.createdAt()), PgTime.ts(d.notifiedAt()));
    }

    @Override
    public List<TaskDependency> of(String taskId) {
        return jdbc.query(SELECT + " WHERE company_id = ? AND task_id = ? ORDER BY created_at", (rs, i) -> row(rs),
                TenantSchema.company(), taskId);
    }

    @Override
    public List<TaskDependency> all() {
        return jdbc.query(SELECT + " WHERE company_id = ?", (rs, i) -> row(rs), TenantSchema.company());
    }

    @Override
    public void markNotified(String taskId, String dependsOn, Instant at) {
        jdbc.update("UPDATE task_dependency SET notified_at = ? WHERE company_id = ? AND task_id = ? AND depends_on = ?",
                PgTime.ts(at), TenantSchema.company(), taskId, dependsOn);
    }

    @Override
    public void clear(String taskId) {
        jdbc.update("DELETE FROM task_dependency WHERE company_id = ? AND task_id = ?", TenantSchema.company(), taskId);
    }

    private static TaskDependency row(ResultSet rs) throws java.sql.SQLException {
        return new TaskDependency(rs.getString(1), rs.getString(2), PgTime.instant(rs, "created_at"),
                PgTime.instant(rs, "notified_at"));
    }
}
