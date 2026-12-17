package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.RunLocationStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;

/** Where an agent or task runs when it isn't the company default ({@code agent_run_location}, {@code task_run_location}). */
public class JdbcRunLocationStore implements RunLocationStore {

    private final JdbcTemplate jdbc;

    public JdbcRunLocationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<String> ofAgent(String userId, String agentId) {
        return jdbc.query("SELECT run_on FROM agent_run_location WHERE company_id = ? AND user_id = ? AND agent_id = ?",
                (rs, n) -> rs.getString(1), TenantContext.require(), userId, agentId).stream().findFirst();
    }

    @Override
    public void setForAgent(String userId, String agentId, String runOn) {
        String company = TenantContext.require();
        if (kept(runOn)) {
            jdbc.update("INSERT INTO agent_run_location (company_id, user_id, agent_id, run_on) VALUES (?, ?, ?, ?) "
                    + "ON CONFLICT (company_id, user_id, agent_id) DO UPDATE SET run_on = EXCLUDED.run_on",
                    company, userId, agentId, runOn);
        } else {
            jdbc.update("DELETE FROM agent_run_location WHERE company_id = ? AND user_id = ? AND agent_id = ?",
                    company, userId, agentId);
        }
    }

    @Override
    public Optional<String> ofTask(String taskId) {
        return jdbc.query("SELECT run_on FROM task_run_location WHERE company_id = ? AND task_id = ?",
                (rs, n) -> rs.getString(1), TenantContext.require(), taskId).stream().findFirst();
    }

    @Override
    public void setForTask(String taskId, String runOn) {
        String company = TenantContext.require();
        if (kept(runOn)) {
            jdbc.update("INSERT INTO task_run_location (company_id, task_id, run_on) VALUES (?, ?, ?) "
                    + "ON CONFLICT (company_id, task_id) DO UPDATE SET run_on = EXCLUDED.run_on", company, taskId, runOn);
        } else {
            jdbc.update("DELETE FROM task_run_location WHERE company_id = ? AND task_id = ?", company, taskId);
        }
    }

    /** Every choice is kept, the cloud too: it may differ from the company's default (null: back to that). */
    private static boolean kept(String runOn) {
        return runOn != null && !runOn.isBlank();
    }
}
