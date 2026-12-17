package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentInvite;
import com.superagent.core.agent.AgentInviteStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Invitations to share an agent ({@code agent_invite}); the invited usernames are kept comma-separated. */
public class PgAgentInviteStore implements AgentInviteStore {

    private final JdbcTemplate jdbc;

    public PgAgentInviteStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<AgentInvite> mapper = (rs, n) -> {
        String names = rs.getString("usernames");
        return new AgentInvite(rs.getString("id"), rs.getString("agent_id"), rs.getString("owner"),
                names == null || names.isEmpty() ? List.of() : Arrays.asList(names.split(",")),
                emptyToNull(rs.getString("session_id")), emptyToNull(rs.getString("message_id")),
                AgentInvite.Status.valueOf(rs.getString("status")),
                PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));
    };

    @Override
    public Optional<AgentInvite> find(String id) {
        return jdbc.query("SELECT * FROM agent_invite WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public List<AgentInvite> forAgent(String agentId) {
        return jdbc.query("SELECT * FROM agent_invite WHERE company_id = ? AND agent_id = ? ORDER BY created_at DESC",
                mapper, TenantSchema.company(), agentId);
    }

    @Override
    public void save(AgentInvite i) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO agent_invite (company_id, id, agent_id, owner, usernames, session_id, message_id, status,
                  created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET agent_id = EXCLUDED.agent_id, owner = EXCLUDED.owner,
                  usernames = EXCLUDED.usernames, session_id = EXCLUDED.session_id, message_id = EXCLUDED.message_id,
                  status = EXCLUDED.status, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), i.id(), i.agentId(), i.owner(), String.join(",", i.usernames()),
                nn(i.sessionId()), nn(i.messageId()), i.status().name(),
                PgTime.ts(i.createdAt() == null ? now : i.createdAt()), PgTime.ts(i.updatedAt() == null ? now : i.updatedAt()));
    }

    private static String nn(String v) {
        return v == null ? "" : v;
    }

    private static String emptyToNull(String v) {
        return v == null || v.isEmpty() ? null : v;
    }
}
