package com.superagent.storage.jdbc;

import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItem;
import com.superagent.core.advancement.WorkItemType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** One row per work item (where it stands, who holds it) and an append-only log. */
public class PgAdvancementStore implements AdvancementStore {

    private static final String ACTED = "'" + AdvanceAction.ANSWER.name() + "','" + AdvanceAction.APPROVE.name() + "','"
            + AdvanceAction.RETRY_STRONGER.name() + "'";

    private final JdbcTemplate jdbc;

    public PgAdvancementStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<WorkItem> itemMapper = (rs, n) -> new WorkItem(WorkItemType.valueOf(rs.getString("item_type")),
            rs.getString("ref_id"), rs.getString("owner"), rs.getString("project_id"), WaitKind.parse(rs.getString("wait_kind")),
            rs.getString("question_id"), rs.getString("state"), rs.getInt("auto_steps"), rs.getBoolean("retried"),
            rs.getString("last_action"), rs.getString("last_reason"), PgTime.instant(rs, "remind_at"),
            rs.getBoolean("reminded"), PgTime.instant(rs, "lease_until"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    private final RowMapper<AdvancementRun> runMapper = (rs, n) -> new AdvancementRun(rs.getString("id"),
            WorkItemType.valueOf(rs.getString("item_type")), rs.getString("ref_id"), rs.getString("owner"),
            WaitKind.parse(rs.getString("wait_kind")), AdvanceAction.valueOf(rs.getString("action")), rs.getString("reason"),
            rs.getString("detail"), PgTime.instant(rs, "at_time"));

    @Override
    public Optional<WorkItem> find(WorkItemType type, String refId) {
        return jdbc.query("SELECT * FROM advancement_item WHERE company_id = ? AND item_type = ? AND ref_id = ?", itemMapper,
                TenantSchema.company(), type.name(), refId).stream().findFirst();
    }

    /** Everything but the lease, which only {@link #claim} and {@link #release} move. */
    @Override
    public void save(WorkItem i) {
        jdbc.update("INSERT INTO advancement_item (company_id, item_type, ref_id, owner, project_id, wait_kind, question_id, "
                        + "state, auto_steps, retried, last_action, last_reason, remind_at, reminded, lease_until, created_at, "
                        + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?)"
                        + " ON CONFLICT (company_id, item_type, ref_id) DO UPDATE SET owner = EXCLUDED.owner,"
                        + " project_id = EXCLUDED.project_id, wait_kind = EXCLUDED.wait_kind,"
                        + " question_id = EXCLUDED.question_id, state = EXCLUDED.state, auto_steps = EXCLUDED.auto_steps,"
                        + " retried = EXCLUDED.retried, last_action = EXCLUDED.last_action,"
                        + " last_reason = EXCLUDED.last_reason, remind_at = EXCLUDED.remind_at,"
                        + " reminded = EXCLUDED.reminded, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), i.type().name(), i.refId(), i.owner(), i.projectId(),
                i.waitKind() == null ? null : i.waitKind().name(), i.questionId(), i.state(), i.autoSteps(), i.retried(),
                i.lastAction(), i.lastReason(), PgTime.ts(i.remindAt()), i.reminded(), PgTime.ts(i.createdAt()),
                PgTime.ts(i.updatedAt()));
    }

    @Override
    public boolean claim(WorkItemType type, String refId, Instant now, Instant until) {
        return jdbc.update("UPDATE advancement_item SET lease_until = ? WHERE company_id = ? AND item_type = ? AND ref_id = ? "
                        + "AND (lease_until IS NULL OR lease_until < ?)",
                PgTime.ts(until), TenantSchema.company(), type.name(), refId, PgTime.ts(now)) == 1;
    }

    @Override
    public void release(WorkItemType type, String refId) {
        jdbc.update("UPDATE advancement_item SET lease_until = NULL WHERE company_id = ? AND item_type = ? AND ref_id = ?",
                TenantSchema.company(), type.name(), refId);
    }

    @Override
    public void log(AdvancementRun r) {
        jdbc.update("INSERT INTO advancement_run (company_id, id, item_type, ref_id, owner, wait_kind, action, reason, detail, "
                        + "at_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), r.id(), r.type().name(), r.refId(), r.owner(),
                r.waitKind() == null ? null : r.waitKind().name(), r.action().name(), r.reason(), r.detail(),
                PgTime.ts(r.at()));
    }

    @Override
    public List<AdvancementRun> runs(String owner, int limit) {
        return owner == null
                ? jdbc.query("SELECT * FROM advancement_run WHERE company_id = ? ORDER BY at_time DESC LIMIT ?", runMapper,
                TenantSchema.company(), limit)
                : jdbc.query("SELECT * FROM advancement_run WHERE company_id = ? AND owner = ? ORDER BY at_time DESC LIMIT ?",
                runMapper, TenantSchema.company(), owner, limit);
    }

    @Override
    public int actedSince(String owner, Instant since) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM advancement_run WHERE company_id = ? AND owner = ? "
                + "AND at_time >= ? AND action IN (" + ACTED + ")", Integer.class, TenantSchema.company(), owner,
                PgTime.ts(since));
        return n == null ? 0 : n;
    }
}
