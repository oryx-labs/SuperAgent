package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskModelChoice;
import com.superagent.core.task.TaskModelChoiceStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

/** How a task's model was chosen, one row per decision ({@code task_model_choice}); only ever appended. */
public class JdbcTaskModelChoiceStore implements TaskModelChoiceStore {



    private final JdbcTemplate jdbc;

    public JdbcTaskModelChoiceStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(TaskModelChoice c) {
        jdbc.update("INSERT INTO task_model_choice (company_id, task_id, seq, decided_by, difficulty, tier, model, cli, judge, "
                        + "candidates, reasoning, created_at, rules_version, purpose) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), c.taskId(), c.seq(), c.by(), c.difficulty(), c.tier(), c.model(), c.cli(), c.judge(), c.candidates(),
                c.reasoning(), PgTime.ts(c.createdAt() == null ? Instant.now() : c.createdAt()), c.rulesVersion(), c.purpose());
    }

    @Override
    public List<TaskModelChoice> list(String taskId) {
        return jdbc.query("SELECT task_id, seq, decided_by, difficulty, tier, model, cli, judge, candidates, reasoning, "
                        + "created_at, rules_version, purpose FROM task_model_choice WHERE company_id = ? AND task_id = ? ORDER BY seq",
                (rs, i) -> new TaskModelChoice(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                        rs.getString(10), PgTime.instant(rs, "created_at"), rs.getString("rules_version"),
                        rs.getString("purpose")),
                TenantSchema.company(), taskId);
    }
}
