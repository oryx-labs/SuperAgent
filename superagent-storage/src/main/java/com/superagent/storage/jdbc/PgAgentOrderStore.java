package com.superagent.storage.jdbc;

import com.superagent.core.agent.AgentOrderStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Each person's order of agents in the sidebar ({@code agent_sidebar_order}). */
public class PgAgentOrderStore implements AgentOrderStore {

    private final JdbcTemplate jdbc;

    public PgAgentOrderStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, Integer> positions(String userId) {
        Map<String, Integer> out = new LinkedHashMap<>();
        jdbc.query("SELECT agent_id, position FROM agent_sidebar_order WHERE company_id = ? AND user_id = ?",
                rs -> { out.put(rs.getString("agent_id"), rs.getInt("position")); }, TenantSchema.company(), userId);
        return out;
    }

    @Override
    public void save(String userId, List<String> orderedAgentIds) {
        String company = TenantSchema.company();
        for (int i = 0; i < orderedAgentIds.size(); i++) {
            jdbc.update("INSERT INTO agent_sidebar_order (company_id, user_id, agent_id, position) VALUES (?, ?, ?, ?) "
                            + "ON CONFLICT (company_id, user_id, agent_id) DO UPDATE SET position = EXCLUDED.position",
                    company, userId, orderedAgentIds.get(i), i);
        }
    }
}
