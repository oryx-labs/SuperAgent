package com.superagent.storage.jdbc;

import com.superagent.core.project.ProjectCommand;
import com.superagent.core.project.ProjectCommandStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** A project's command queue in PostgreSQL, per company. */
public class PgProjectCommandStore implements ProjectCommandStore {

    private final JdbcTemplate jdbc;

    public PgProjectCommandStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ProjectCommand> mapper = (rs, n) -> new ProjectCommand(
            rs.getString("id"), rs.getString("project_id"), rs.getString("source"), rs.getString("sender"),
            rs.getString("content"), rs.getString("status"), rs.getString("external_key"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "handled_at"), taskIds(rs.getString("task_ids")));

    private static List<String> taskIds(String raw) {
        return raw == null || raw.isBlank() ? List.of()
                : java.util.Arrays.stream(raw.split(",")).map(String::strip).filter(t -> !t.isEmpty()).toList();
    }

    private static String taskIds(List<String> ids) {
        return ids == null || ids.isEmpty() ? null : String.join(",", ids);
    }

    @Override
    public void save(ProjectCommand c) {
        jdbc.update("""
                INSERT INTO project_command (company_id, id, project_id, source, sender, content, status, external_key,
                  created_at, handled_at, task_ids)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET source = EXCLUDED.source, sender = EXCLUDED.sender,
                  content = EXCLUDED.content, status = EXCLUDED.status, external_key = EXCLUDED.external_key,
                  handled_at = EXCLUDED.handled_at, task_ids = EXCLUDED.task_ids
                """, TenantSchema.company(), c.id(), c.projectId(), c.source(), c.sender(), c.content(), c.status(),
                c.externalKey(), PgTime.ts(c.createdAt()), PgTime.ts(c.handledAt()), taskIds(c.taskIds()));
    }

    @Override
    public Optional<ProjectCommand> find(String id) {
        return jdbc.query("SELECT * FROM project_command WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<ProjectCommand> findByExternal(String projectId, String externalKey) {
        return jdbc.query("SELECT * FROM project_command WHERE company_id = ? AND project_id = ? AND external_key = ?",
                mapper, TenantSchema.company(), projectId, externalKey).stream().findFirst();
    }

    @Override
    public List<ProjectCommand> list(String projectId) {
        return jdbc.query("SELECT * FROM project_command WHERE company_id = ? AND project_id = ? "
                + "ORDER BY created_at DESC, id DESC", mapper, TenantSchema.company(), projectId);
    }

    @Override
    public List<ProjectCommand> listPending(String projectId) {
        return jdbc.query("SELECT * FROM project_command WHERE company_id = ? AND project_id = ? AND status = ? "
                + "ORDER BY created_at ASC, id ASC", mapper, TenantSchema.company(), projectId,
                ProjectCommand.STATUS_PENDING);
    }

    @Override
    public void markHandled(String projectId, List<String> ids, List<String> taskIds, Instant at) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String tasks = taskIds(taskIds);
        for (String id : ids) {
            jdbc.update("UPDATE project_command SET status = ?, handled_at = ?, task_ids = ? "
                            + "WHERE company_id = ? AND project_id = ? AND id = ? AND status = ?",
                    ProjectCommand.STATUS_HANDLED, PgTime.ts(at), tasks, TenantSchema.company(), projectId, id,
                    ProjectCommand.STATUS_PENDING);
        }
    }

    @Override
    public int deleteHandledBefore(Instant before) {
        return jdbc.update("DELETE FROM project_command WHERE company_id = ? AND status = ? "
                        + "AND COALESCE(handled_at, created_at) < ?",
                TenantSchema.company(), ProjectCommand.STATUS_HANDLED, PgTime.ts(before));
    }

    @Override
    public List<String> projectsWithPending() {
        return jdbc.queryForList("SELECT DISTINCT project_id FROM project_command WHERE company_id = ? AND status = ?",
                String.class, TenantSchema.company(), ProjectCommand.STATUS_PENDING);
    }
}
