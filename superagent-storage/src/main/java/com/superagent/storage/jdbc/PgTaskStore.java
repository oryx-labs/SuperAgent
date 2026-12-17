package com.superagent.storage.jdbc;

import com.superagent.core.chat.AgentType;
import com.superagent.core.task.AssigneeType;
import com.superagent.core.task.HumanTaskState;
import com.superagent.core.task.MergeState;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskSource;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Tasks ({@code task}), and the last number each company handed out ({@code task_seq}, a counter, so a deleted task's
 * number is never reused). A save writes the whole row.
 */
public class PgTaskStore implements TaskStore {

    private static final String COLUMNS =
            "(company_id, id, title, brief, source, repo, branch, flow, status, progress, spend, model, agent_type, "
                    + "workspace_dir, created_by, error, created_at, started_at, finished_at, updated_at, tier, "
                    + "assignee_type, assignee_user_id, human_state, merge_state, merge_requested_at, merged_by, "
                    + "merged_at, merge_note, seq)";

    private final JdbcTemplate jdbc;

    public PgTaskStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Task> mapper = (rs, n) -> new Task(
            rs.getString("id"),
            rs.getString("title"),
            emptyToNull(rs.getString("brief")),
            TaskSource.valueOf(rs.getString("source")),
            emptyToNull(rs.getString("repo")),
            emptyToNull(rs.getString("branch")),
            emptyToNull(rs.getString("flow")),
            TaskStatus.valueOf(rs.getString("status")),
            rs.getInt("progress"),
            rs.getBigDecimal("spend"),
            emptyToNull(rs.getString("model")),
            AgentType.valueOf(rs.getString("agent_type")),
            emptyToNull(rs.getString("workspace_dir")),
            emptyToNull(rs.getString("created_by")),
            emptyToNull(rs.getString("error")),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "started_at"),
            PgTime.instant(rs, "finished_at"),
            PgTime.instant(rs, "updated_at"),
            emptyToNull(rs.getString("tier")),
            AssigneeType.valueOf(rs.getString("assignee_type")),
            emptyToNull(rs.getString("assignee_user_id")),
            rs.getString("human_state") == null ? null : HumanTaskState.valueOf(rs.getString("human_state")),
            MergeState.valueOf(rs.getString("merge_state")),
            PgTime.instant(rs, "merge_requested_at"),
            emptyToNull(rs.getString("merged_by")),
            PgTime.instant(rs, "merged_at"),
            emptyToNull(rs.getString("merge_note")));

    @Override
    public List<Task> listTasks() {
        return jdbc.query("SELECT * FROM task WHERE company_id = ? ORDER BY created_at DESC", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<Task> findTask(String id) {
        return jdbc.query("SELECT * FROM task WHERE company_id = ? AND id = ?", mapper, TenantSchema.company(), id)
                .stream().findFirst();
    }

    @Override
    public Task save(Task t) {
        jdbc.update("""
                INSERT INTO task (company_id, id, title, brief, source, repo, branch, flow, status, progress, spend,
                  model, agent_type, workspace_dir, created_by, error, created_at, started_at, finished_at, updated_at,
                  tier, assignee_type, assignee_user_id, human_state, merge_state, merge_requested_at, merged_by,
                  merged_at, merge_note, seq) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                  ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET title = EXCLUDED.title, brief = EXCLUDED.brief,
                  source = EXCLUDED.source, repo = EXCLUDED.repo, branch = EXCLUDED.branch, flow = EXCLUDED.flow,
                  status = EXCLUDED.status, progress = EXCLUDED.progress, spend = EXCLUDED.spend,
                  model = EXCLUDED.model, agent_type = EXCLUDED.agent_type, workspace_dir = EXCLUDED.workspace_dir,
                  created_by = EXCLUDED.created_by, error = EXCLUDED.error, created_at = EXCLUDED.created_at,
                  started_at = EXCLUDED.started_at, finished_at = EXCLUDED.finished_at,
                  updated_at = EXCLUDED.updated_at, tier = EXCLUDED.tier, assignee_type = EXCLUDED.assignee_type,
                  assignee_user_id = EXCLUDED.assignee_user_id, human_state = EXCLUDED.human_state,
                  merge_state = EXCLUDED.merge_state, merge_requested_at = EXCLUDED.merge_requested_at,
                  merged_by = EXCLUDED.merged_by, merged_at = EXCLUDED.merged_at, merge_note = EXCLUDED.merge_note,
                  seq = COALESCE(EXCLUDED.seq, task.seq)
                """, params(t));
        return t;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM task WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    /**
     * One statement: the counter is bumped (or started at the highest number in use) and the task takes the result.
     * Because the bump and the read are the same statement, two tasks never share a number, and no explicit
     * transaction is needed.
     */
    @Override
    public void assignNumber(String id) {
        String company = TenantSchema.company();
        jdbc.queryForObject("""
                WITH bumped AS (
                  INSERT INTO task_seq (company_id, last_seq)
                  VALUES (?, COALESCE((SELECT MAX(seq) FROM task WHERE company_id = ?), 0) + 1)
                  ON CONFLICT (company_id) DO UPDATE SET last_seq = task_seq.last_seq + 1
                  RETURNING last_seq
                ), numbered AS (
                  UPDATE task SET seq = (SELECT last_seq FROM bumped)
                  WHERE company_id = ? AND id = ? AND seq IS NULL
                )
                SELECT last_seq FROM bumped
                """, Long.class, company, company, company, id);
    }

    @Override
    public Map<String, Long> numbers() {
        Map<String, Long> out = new HashMap<>();
        jdbc.query("SELECT id, seq FROM task WHERE company_id = ? AND seq IS NOT NULL",
                rs -> { out.put(rs.getString("id"), rs.getLong("seq")); }, TenantSchema.company());
        return out;
    }

    private Object[] params(Task t) {
        return new Object[]{
                TenantSchema.company(), t.id(), t.title(), nn(t.brief()), t.source().name(), nn(t.repo()),
                nn(t.branch()), nn(t.flow()), t.status().name(), t.progress(),
                t.spend() == null ? BigDecimal.ZERO : t.spend(), nn(t.model()), t.agentType().name(),
                nn(t.workspaceDir()), nn(t.createdBy()), nn(t.error()), PgTime.ts(t.createdAt()),
                PgTime.ts(t.startedAt()), PgTime.ts(t.finishedAt()), PgTime.ts(t.updatedAt()), nn(t.tier()),
                t.assigneeType().name(), t.assigneeUserId(), t.humanState() == null ? null : t.humanState().name(),
                t.mergeState().name(), PgTime.ts(t.mergeRequestedAt()), t.mergedBy(), PgTime.ts(t.mergedAt()),
                t.mergeNote(), null};
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
