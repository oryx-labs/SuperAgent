package com.superagent.storage.jdbc;

import com.superagent.core.automation.Automation;
import com.superagent.core.automation.AutomationRun;
import com.superagent.core.automation.AutomationStore;
import com.superagent.core.automation.AutomationType;
import com.superagent.core.automation.OverlapPolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/**
 * Scheduled and one-off automations ({@code automation}) and what each firing did ({@code automation_run},
 * append-only). A save keeps when the automation was created; everything else follows the new row.
 */
public class PgAutomationStore implements AutomationStore {

    private final JdbcTemplate jdbc;

    public PgAutomationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Automation> mapper = (rs, n) -> new Automation(
            rs.getString("id"),
            rs.getString("name"),
            rs.getString("prompt"),
            AutomationType.valueOf(rs.getString("type")),
            emptyToNull(rs.getString("cron")),
            PgTime.instant(rs, "run_at"),
            rs.getString("timezone"),
            emptyToNull(rs.getString("model")),
            OverlapPolicy.valueOf(rs.getString("overlap_policy")),
            rs.getBoolean("enabled"),
            rs.getString("source"),
            emptyToNull(rs.getString("owner")),
            emptyToNull(rs.getString("api_token_hash")),
            PgTime.instant(rs, "next_run_at"),
            PgTime.instant(rs, "last_run_at"),
            emptyToNull(rs.getString("last_task_id")),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"),
            emptyToNull(rs.getString("tier")),
            rs.getBoolean("prompt_pending_confirm"));

    private final RowMapper<AutomationRun> runMapper = (rs, n) -> new AutomationRun(
            rs.getString("id"),
            rs.getString("automation_id"),
            rs.getString("trigger_kind"),
            emptyToNull(rs.getString("task_id")),
            emptyToNull(rs.getString("skipped_reason")),
            PgTime.instant(rs, "fired_at"));

    @Override
    public List<Automation> list() {
        return jdbc.query("SELECT * FROM automation WHERE company_id = ? ORDER BY created_at DESC", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<Automation> find(String id) {
        return jdbc.query("SELECT * FROM automation WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Automation save(Automation a) {
        jdbc.update("""
                INSERT INTO automation (company_id, id, name, prompt, type, cron, run_at, timezone, model,
                  overlap_policy, enabled, source, owner, api_token_hash, next_run_at, last_run_at, last_task_id,
                  created_at, updated_at, tier, prompt_pending_confirm)
                 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET name = EXCLUDED.name, prompt = EXCLUDED.prompt,
                  type = EXCLUDED.type, cron = EXCLUDED.cron, run_at = EXCLUDED.run_at,
                  timezone = EXCLUDED.timezone, model = EXCLUDED.model, overlap_policy = EXCLUDED.overlap_policy,
                  enabled = EXCLUDED.enabled, source = EXCLUDED.source, owner = EXCLUDED.owner,
                  api_token_hash = EXCLUDED.api_token_hash, next_run_at = EXCLUDED.next_run_at,
                  last_run_at = EXCLUDED.last_run_at, last_task_id = EXCLUDED.last_task_id,
                  updated_at = EXCLUDED.updated_at, tier = EXCLUDED.tier,
                  prompt_pending_confirm = EXCLUDED.prompt_pending_confirm
                """, TenantSchema.company(), a.id(), a.name(), a.prompt(), a.type().name(), nn(a.cron()),
                PgTime.ts(a.runAt()), a.timezone(), nn(a.model()), a.overlap().name(), a.enabled(), a.source(),
                nn(a.owner()), nn(a.apiTokenHash()), PgTime.ts(a.nextRunAt()), PgTime.ts(a.lastRunAt()),
                nn(a.lastTaskId()), PgTime.ts(a.createdAt()), PgTime.ts(a.updatedAt()), nn(a.tier()),
                a.promptPendingConfirm());
        return a;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM automation WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    @Override
    public void appendRun(AutomationRun r) {
        jdbc.update("INSERT INTO automation_run (company_id, id, automation_id, trigger_kind, task_id, "
                        + "skipped_reason, fired_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), r.id(), r.automationId(), r.trigger(), nn(r.taskId()), nn(r.skippedReason()),
                PgTime.ts(r.firedAt()));
    }

    @Override
    public List<AutomationRun> listRuns(String automationId, int limit) {
        return jdbc.query("SELECT * FROM automation_run WHERE company_id = ? AND automation_id = ? "
                + "ORDER BY fired_at DESC LIMIT ?", runMapper, TenantSchema.company(), automationId, limit);
    }

    @Override
    public Optional<AutomationRun> findRunByTask(String taskId) {
        return jdbc.query("SELECT * FROM automation_run WHERE company_id = ? AND task_id = ? "
                + "ORDER BY fired_at DESC LIMIT 1", runMapper, TenantSchema.company(), taskId).stream().findFirst();
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
