package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentGroup;
import com.superagent.core.agent.AgentGroupStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Sidebar groups: one table for the groups, one for which group each agent is in (per user). */
public class PgAgentGroupStore implements AgentGroupStore {

    private final JdbcTemplate jdbc;

    public PgAgentGroupStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<AgentGroup> groups(String userId) {
        return jdbc.query("SELECT id, name, position, created_at FROM agent_group WHERE company_id = ? AND user_id = ?"
                        + " ORDER BY position, created_at",
                (rs, i) -> new AgentGroup(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getTimestamp(4).toInstant()),
                TenantSchema.company(), userId);
    }

    @Override
    public Optional<AgentGroup> find(String userId, String groupId) {
        return groups(userId).stream().filter(g -> g.id().equals(groupId)).findFirst();
    }

    @Override
    public void save(String userId, AgentGroup g) {
        jdbc.update("INSERT INTO agent_group (company_id, user_id, id, name, position, created_at) VALUES (?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (company_id, user_id, id) DO UPDATE SET name = EXCLUDED.name, "
                        + "position = EXCLUDED.position, created_at = EXCLUDED.created_at",
                TenantSchema.company(), userId, g.id(), g.name(), g.position(), Timestamp.from(g.createdAt()));
    }

    @Override
    public void delete(String userId, String groupId) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM agent_group_item WHERE company_id = ? AND user_id = ? AND group_id = ?", company, userId, groupId);
        jdbc.update("DELETE FROM agent_group WHERE company_id = ? AND user_id = ? AND id = ?", company, userId, groupId);
    }

    @Override
    public Map<String, String> placements(String userId) {
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT agent_id, group_id FROM agent_group_item WHERE company_id = ? AND user_id = ?",
                rs -> { out.put(rs.getString(1), rs.getString(2)); }, TenantSchema.company(), userId);
        return out;
    }

    @Override
    public void place(String userId, String agentId, String groupId) {
        String company = TenantSchema.company();
        if (groupId == null) {
            jdbc.update("DELETE FROM agent_group_item WHERE company_id = ? AND user_id = ? AND agent_id = ?", company, userId, agentId);
        } else {
            jdbc.update("INSERT INTO agent_group_item (company_id, user_id, agent_id, group_id) VALUES (?, ?, ?, ?) "
                            + "ON CONFLICT (company_id, user_id, agent_id) DO UPDATE SET group_id = EXCLUDED.group_id",
                    company, userId, agentId, groupId);
        }
    }
}
