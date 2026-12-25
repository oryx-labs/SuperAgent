package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentSessionState;
import com.superagent.core.agent.AgentSessionStateStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Optional;

/** An agent's current-session bookkeeping ({@code agent_session_state}), one row each. */
public class PgAgentSessionStateStore implements AgentSessionStateStore {

    private final JdbcTemplate jdbc;

    public PgAgentSessionStateStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<AgentSessionState> mapper = (rs, n) -> new AgentSessionState(
            rs.getString("agent_id"),
            PgTime.instant(rs, "summarized_until"),
            emptyToNull(rs.getString("last_model")),
            rs.getInt("session_failures"),
            PgTime.instant(rs, "updated_at"));

    @Override
    public Optional<AgentSessionState> find(String agentId) {
        return jdbc.query("SELECT * FROM agent_session_state WHERE company_id = ? AND agent_id = ?"
                + " AND deleted_at IS NULL", mapper, TenantSchema.company(), agentId).stream().findFirst();
    }

    @Override
    public AgentSessionState save(AgentSessionState s) {
        jdbc.update("""
                INSERT INTO agent_session_state (company_id, agent_id, summarized_until, last_model, session_failures,
                  updated_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, agent_id) DO UPDATE SET summarized_until = EXCLUDED.summarized_until,
                  last_model = EXCLUDED.last_model, session_failures = EXCLUDED.session_failures,
                  updated_at = EXCLUDED.updated_at, deleted_at = NULL, deleted_by = NULL, delete_reason = NULL
                """, TenantSchema.company(), s.agentId(), PgTime.ts(s.summarizedUntil()), nn(s.lastModel()),
                s.sessionFailures(), PgTime.ts(s.updatedAt()));
        return s;
    }

    @Override
    public void softDelete(String agentId, String by, String reason, Instant at) {
        jdbc.update("UPDATE agent_session_state SET deleted_at = ?, deleted_by = ?, delete_reason = ?"
                        + " WHERE company_id = ? AND agent_id = ? AND deleted_at IS NULL",
                PgTime.ts(at), by, reason, TenantSchema.company(), agentId);
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
