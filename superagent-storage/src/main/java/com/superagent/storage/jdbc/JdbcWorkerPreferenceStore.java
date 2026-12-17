package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.WorkerPreferenceStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Optional;

/** Employees' preferred Workers, per company. */
public class JdbcWorkerPreferenceStore implements WorkerPreferenceStore {

    private final JdbcTemplate jdbc;

    public JdbcWorkerPreferenceStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<String> find(String userId, String runOn) {
        return jdbc.query("SELECT worker_id FROM worker_preference WHERE company_id = ? AND user_id = ? AND run_on = ?",
                (rs, n) -> rs.getString(1), TenantContext.require(), userId, runOn).stream().findFirst();
    }

    @Override
    public void save(String userId, String runOn, String workerId, Instant at) {
        jdbc.update("INSERT INTO worker_preference (company_id, user_id, run_on, worker_id, last_run_at) "
                        + "VALUES (?, ?, ?, ?, ?) ON CONFLICT (company_id, user_id, run_on) DO UPDATE SET"
                        + " worker_id = EXCLUDED.worker_id, last_run_at = EXCLUDED.last_run_at",
                TenantContext.require(), userId, runOn, workerId, PgTime.ts(at));
    }
}
