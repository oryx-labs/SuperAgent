package com.superagent.storage.jdbc;

import com.superagent.core.worker.EmployeeDropStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

/** One row per departed employee, the latest time they left. */
public class JdbcEmployeeDropStore implements EmployeeDropStore {

    private final JdbcTemplate jdbc;

    public JdbcEmployeeDropStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(String userId, Instant at) {
        jdbc.update("INSERT INTO employee_drop (company_id, user_id, left_at) VALUES (?, ?, ?)"
                + " ON CONFLICT (company_id, user_id) DO UPDATE SET left_at = EXCLUDED.left_at",
                TenantSchema.company(), userId, PgTime.ts(at));
    }

    @Override
    public List<String> since(Instant from) {
        return jdbc.queryForList("SELECT user_id FROM employee_drop WHERE company_id = ? AND left_at >= ? ORDER BY left_at",
                String.class, TenantSchema.company(), PgTime.ts(from));
    }
}
