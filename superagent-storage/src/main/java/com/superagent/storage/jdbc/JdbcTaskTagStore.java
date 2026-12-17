package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskTagStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A task's tags ({@code task_tag}), newline-separated in one row (a tag never contains a newline). */
public class JdbcTaskTagStore implements TaskTagStore {



    private final JdbcTemplate jdbc;

    public JdbcTaskTagStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void set(String taskId, List<String> tags) {
        String joined = String.join("\n", tags);
        jdbc.update("""
                INSERT INTO task_tag (company_id, task_id, tags, updated_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (company_id, task_id) DO UPDATE SET tags = EXCLUDED.tags, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), taskId, joined, PgTime.ts(Instant.now()));
    }

    @Override
    public List<String> tags(String taskId) {
        return jdbc.queryForList("SELECT tags FROM task_tag WHERE company_id = ? AND task_id = ?",
                String.class, TenantSchema.company(), taskId).stream().findFirst().map(JdbcTaskTagStore::split).orElse(List.of());
    }

    @Override
    public Map<String, List<String>> all() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        jdbc.query("SELECT task_id, tags FROM task_tag WHERE company_id = ?", rs -> {
            List<String> tags = split(rs.getString(2));
            if (!tags.isEmpty()) {
                out.put(rs.getString(1), tags);
            }
        }, TenantSchema.company());
        return out;
    }

    private static List<String> split(String joined) {
        return joined == null || joined.isBlank() ? List.of()
                : Arrays.stream(joined.split("\n")).map(String::strip).filter(t -> !t.isEmpty()).toList();
    }
}
