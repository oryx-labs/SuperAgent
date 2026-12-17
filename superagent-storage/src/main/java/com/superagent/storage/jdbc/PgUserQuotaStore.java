package com.superagent.storage.jdbc;

import com.superagent.core.quota.UserQuotaStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

/** Per-person limits and the reminders sent, both per company. */
public class PgUserQuotaStore implements UserQuotaStore {

    private final JdbcTemplate jdbc;

    public PgUserQuotaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, Double> limits() {
        Map<String, Double> out = new LinkedHashMap<>();
        jdbc.query("SELECT user_id, monthly_usd FROM user_quota WHERE company_id = ?",
                rs -> { out.put(rs.getString("user_id"), rs.getDouble("monthly_usd")); }, TenantSchema.company());
        return out;
    }

    @Override
    public void setLimit(String userId, Double usd) {
        String company = TenantSchema.company();
        if (usd == null) {
            jdbc.update("DELETE FROM user_quota WHERE company_id = ? AND user_id = ?", company, userId);
        } else {
            jdbc.update("INSERT INTO user_quota (company_id, user_id, monthly_usd) VALUES (?, ?, ?) "
                    + "ON CONFLICT (company_id, user_id) DO UPDATE SET monthly_usd = EXCLUDED.monthly_usd",
                    company, userId, usd);
        }
    }

    /** False when this reminder went out before; no error is raised for that, so a surrounding transaction survives. */
    @Override
    public boolean markReminded(String userId, String month, int percent) {
        return jdbc.update("INSERT INTO user_quota_reminder (company_id, user_id, month, percent) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT DO NOTHING", TenantSchema.company(), userId, month, percent) == 1;
    }
}
