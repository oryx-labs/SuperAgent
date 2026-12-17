package com.superagent.storage.jdbc;

import com.superagent.core.settings.SystemSettingStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** A company's settings, one row per key ({@code system_setting}). */
public class PgSystemSettingStore implements SystemSettingStore {

    private final JdbcTemplate jdbc;

    public PgSystemSettingStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, String> all() {
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT setting_key, setting_value FROM system_setting WHERE company_id = ? ORDER BY setting_key",
                rs -> {
                    out.put(rs.getString("setting_key"), rs.getString("setting_value"));
                }, TenantSchema.company());
        return out;
    }

    @Override
    public void put(String key, String value) {
        jdbc.update("""
                INSERT INTO system_setting (company_id, setting_key, setting_value, updated_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (company_id, setting_key) DO UPDATE
                  SET setting_value = EXCLUDED.setting_value, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), key, value == null ? "" : value, PgTime.ts(Instant.now()));
    }
}
