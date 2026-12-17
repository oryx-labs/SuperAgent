package com.superagent.storage.jdbc;

import com.superagent.core.agent.SuperAgentWork;
import com.superagent.core.agent.SuperAgentWorkEvent;
import com.superagent.core.agent.SuperAgentWorkStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/**
 * Work a SuperAgent handed out ({@code superagent_work}, one row per task) and what happened to it
 * ({@code superagent_work_event}, append-only). A save keeps who it was for, when and from which reply it was handed
 * out; the rest follows the work.
 */
public class PgSuperAgentWorkStore implements SuperAgentWorkStore {

    private final JdbcTemplate jdbc;

    public PgSuperAgentWorkStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<SuperAgentWork> mapper = (rs, n) -> new SuperAgentWork(
            rs.getString("task_id"),
            rs.getString("owner"),
            emptyToNull(rs.getString("plan_id")),
            rs.getString("title"),
            emptyToNull(rs.getString("member_id")),
            emptyToNull(rs.getString("member_name")),
            rs.getString("status"),
            emptyToNull(rs.getString("summary")),
            PgTime.instant(rs, "assigned_at"),
            PgTime.instant(rs, "finished_at"),
            PgTime.instant(rs, "updated_at"),
            emptyToNull(rs.getString("message_id")));

    private final RowMapper<SuperAgentWorkEvent> eventMapper = (rs, n) -> new SuperAgentWorkEvent(
            rs.getString("id"),
            rs.getString("task_id"),
            rs.getString("owner"),
            rs.getString("kind"),
            emptyToNull(rs.getString("detail")),
            PgTime.instant(rs, "at_time"));

    @Override
    public List<SuperAgentWork> list(String owner) {
        return jdbc.query("SELECT * FROM superagent_work WHERE company_id = ? AND owner = ? ORDER BY assigned_at DESC",
                mapper, TenantSchema.company(), owner);
    }

    @Override
    public Optional<SuperAgentWork> find(String taskId) {
        return jdbc.query("SELECT * FROM superagent_work WHERE company_id = ? AND task_id = ?", mapper,
                TenantSchema.company(), taskId).stream().findFirst();
    }

    @Override
    public SuperAgentWork save(SuperAgentWork w) {
        jdbc.update("""
                INSERT INTO superagent_work (company_id, task_id, owner, plan_id, title, member_id, member_name, status,
                  summary, assigned_at, finished_at, updated_at, message_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, task_id) DO UPDATE SET plan_id = EXCLUDED.plan_id, title = EXCLUDED.title,
                  member_id = EXCLUDED.member_id, member_name = EXCLUDED.member_name, status = EXCLUDED.status,
                  summary = EXCLUDED.summary, finished_at = EXCLUDED.finished_at, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), w.taskId(), w.owner(), nn(w.planId()), w.title(), nn(w.memberId()),
                nn(w.memberName()), w.status(), nn(w.summary()), PgTime.ts(w.assignedAt()), PgTime.ts(w.finishedAt()),
                PgTime.ts(w.updatedAt()), nn(w.messageId()));
        return w;
    }

    @Override
    public void appendEvent(SuperAgentWorkEvent e) {
        jdbc.update("INSERT INTO superagent_work_event (company_id, id, task_id, owner, kind, detail, at_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), e.id(), e.taskId(), e.owner(), e.kind(), nn(e.detail()), PgTime.ts(e.at()));
    }

    @Override
    public List<SuperAgentWorkEvent> events(String taskId) {
        return jdbc.query("SELECT * FROM superagent_work_event WHERE company_id = ? AND task_id = ? ORDER BY at_time",
                eventMapper, TenantSchema.company(), taskId);
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
