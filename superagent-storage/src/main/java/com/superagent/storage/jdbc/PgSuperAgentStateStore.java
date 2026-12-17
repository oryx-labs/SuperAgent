package com.superagent.storage.jdbc;

import com.superagent.core.agent.SuperAgentState;
import com.superagent.core.agent.SuperAgentStateStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** Each person's SuperAgent: how far its background queue got, and the plan it is following ({@code superagent_state}). */
public class PgSuperAgentStateStore implements SuperAgentStateStore {

    private final JdbcTemplate jdbc;

    public PgSuperAgentStateStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<SuperAgentState> mapper = (rs, n) -> new SuperAgentState(
            rs.getString("owner"),
            rs.getString("agent_id"),
            PgTime.instant(rs, "processed_until"),
            emptyToNull(rs.getString("plan_id")),
            emptyToNull(rs.getString("plan_status")),
            emptyToNull(rs.getString("plan_json")),
            emptyToNull(rs.getString("tracked_json")),
            PgTime.instant(rs, "updated_at"));

    @Override
    public List<SuperAgentState> list() {
        return jdbc.query("SELECT * FROM superagent_state WHERE company_id = ?", mapper, TenantSchema.company());
    }

    @Override
    public Optional<SuperAgentState> find(String owner) {
        return jdbc.query("SELECT * FROM superagent_state WHERE company_id = ? AND owner = ?", mapper,
                TenantSchema.company(), owner).stream().findFirst();
    }

    @Override
    public SuperAgentState save(SuperAgentState s) {
        jdbc.update("""
                INSERT INTO superagent_state (company_id, owner, agent_id, processed_until, plan_id, plan_status,
                  plan_json, tracked_json, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, owner) DO UPDATE SET agent_id = EXCLUDED.agent_id,
                  processed_until = EXCLUDED.processed_until, plan_id = EXCLUDED.plan_id,
                  plan_status = EXCLUDED.plan_status, plan_json = EXCLUDED.plan_json,
                  tracked_json = EXCLUDED.tracked_json, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), s.owner(), s.agentId(), PgTime.ts(s.processedUntil()), nn(s.planId()),
                nn(s.planStatus()), nn(s.planJson()), nn(s.trackedJson()), PgTime.ts(s.updatedAt()));
        return s;
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
