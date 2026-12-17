package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentMember;
import com.superagent.core.agent.AgentMemberStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;

/**
 * Who shares an agent ({@code agent_member}): one row per agent and person; leaving keeps the row with
 * {@code active = FALSE}.
 */
public class PgAgentMemberStore implements AgentMemberStore {

    private final JdbcTemplate jdbc;

    public PgAgentMemberStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<AgentMember> mapper = (rs, n) -> new AgentMember(rs.getString("agent_id"),
            rs.getString("username"), rs.getString("added_by"), rs.getBoolean("active"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    @Override
    public List<AgentMember> members(String agentId) {
        return jdbc.query("SELECT * FROM agent_member WHERE company_id = ? AND agent_id = ? AND active ORDER BY created_at",
                mapper, TenantSchema.company(), agentId);
    }

    @Override
    public List<String> agentsOf(String username) {
        return jdbc.query("SELECT agent_id FROM agent_member WHERE company_id = ? AND username = ? AND active",
                (rs, n) -> rs.getString("agent_id"), TenantSchema.company(), username);
    }

    @Override
    public void save(AgentMember m) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO agent_member (company_id, agent_id, username, added_by, active, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, agent_id, username) DO UPDATE SET added_by = EXCLUDED.added_by,
                  active = EXCLUDED.active, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), m.agentId(), m.username(), m.addedBy() == null ? "" : m.addedBy(),
                m.active(), PgTime.ts(m.createdAt() == null ? now : m.createdAt()),
                PgTime.ts(m.updatedAt() == null ? now : m.updatedAt()));
    }
}
