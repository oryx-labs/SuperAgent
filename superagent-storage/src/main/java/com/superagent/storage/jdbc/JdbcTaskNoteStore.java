package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskNoteStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** A task's named notes ({@code task_note}): one row per task and name. */
public class JdbcTaskNoteStore implements TaskNoteStore {


    private final JdbcTemplate jdbc;

    public JdbcTaskNoteStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void put(String taskId, String name, String content) {
        java.sql.Timestamp now = PgTime.ts(Instant.now());
        jdbc.update("INSERT INTO task_note (company_id, task_id, name, content, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (company_id, task_id, name) DO UPDATE SET content = EXCLUDED.content, "
                        + "updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), taskId, name, content, now, now);
    }

    @Override
    public Map<String, String> notes(String taskId) {
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT name, content FROM task_note WHERE company_id = ? AND task_id = ? ORDER BY created_at, name",
                rs -> {
                    out.put(rs.getString(1), rs.getString(2));
                }, TenantSchema.company(), taskId);
        return out;
    }
}
