package com.superagent.storage.jdbc;

import com.superagent.core.task.TaskAgentStore;
import com.superagent.core.task.TaskOrigin;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Which agent set each task off ({@code task_agent}), with the conversation and reply it came from. One row per task:
 * linking again replaces the row.
 */
public class PgTaskAgentStore implements TaskAgentStore {

    private final JdbcTemplate jdbc;

    public PgTaskAgentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void link(String taskId, String agentId, String sessionId, String messageId) {
        if (taskId == null || agentId == null) {
            return;
        }
        jdbc.update("""
                INSERT INTO task_agent (company_id, task_id, agent_id, session_id, message_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, task_id) DO UPDATE SET agent_id = EXCLUDED.agent_id,
                  session_id = EXCLUDED.session_id, message_id = EXCLUDED.message_id,
                  created_at = EXCLUDED.created_at
                """, TenantSchema.company(), taskId, agentId, sessionId, messageId, PgTime.ts(Instant.now()));
    }

    @Override
    public List<String> tasksForAgent(String agentId) {
        if (agentId == null) {
            return List.of();
        }
        return jdbc.queryForList("SELECT task_id FROM task_agent WHERE company_id = ? AND agent_id = ? "
                + "ORDER BY created_at DESC", String.class, TenantSchema.company(), agentId);
    }

    @Override
    public Optional<String> agentOf(String taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        return jdbc.queryForList("SELECT agent_id FROM task_agent WHERE company_id = ? AND task_id = ?",
                String.class, TenantSchema.company(), taskId).stream().findFirst();
    }

    @Override
    public Optional<TaskOrigin> origin(String taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        return origins(" AND task_id = ?", taskId).stream().findFirst();
    }

    @Override
    public List<TaskOrigin> originsForAgent(String agentId) {
        if (agentId == null) {
            return List.of();
        }
        return origins(" AND agent_id = ? ORDER BY created_at DESC", agentId);
    }

    private List<TaskOrigin> origins(String condition, String arg) {
        return jdbc.query("SELECT task_id, agent_id, session_id, message_id FROM task_agent "
                        + "WHERE company_id = ?" + condition,
                (rs, i) -> new TaskOrigin(rs.getString(1), rs.getString(2), blankToNull(rs.getString(3)),
                        blankToNull(rs.getString(4))), TenantSchema.company(), arg);
    }

    private static String blankToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
