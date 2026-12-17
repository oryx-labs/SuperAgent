package com.superagent.storage.jdbc;

import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** A company's agents ({@code agent}); {@code update} writes the whole row, inserting it if it is not there yet. */
public class PgAgentStore implements AgentStore {

    private static final String COLUMNS = "(company_id, id, name, avatar, character_key, persona, model, status, owner, "
            + "kind, created_at, updated_at, tier)";
    private static final String VALUES = " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;

    public PgAgentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Agent> mapper = (rs, n) -> new Agent(
            rs.getString("id"),
            rs.getString("name"),
            emptyToNull(rs.getString("avatar")),
            emptyToNull(rs.getString("character_key")),
            emptyToNull(rs.getString("persona")),
            emptyToNull(rs.getString("model")),
            AgentStatus.valueOf(rs.getString("status")),
            emptyToNull(rs.getString("owner")),
            AgentKind.valueOf(rs.getString("kind")),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"),
            emptyToNull(rs.getString("tier")));

    @Override
    public Agent create(Agent a) {
        jdbc.update("INSERT INTO agent " + COLUMNS + VALUES, params(a));
        return a;
    }

    @Override
    public Optional<Agent> find(String id) {
        return jdbc.query("SELECT * FROM agent WHERE company_id = ? AND id = ?", mapper, TenantSchema.company(), id)
                .stream().findFirst();
    }

    @Override
    public List<Agent> list() {
        return jdbc.query("SELECT * FROM agent WHERE company_id = ? ORDER BY updated_at DESC", mapper,
                TenantSchema.company());
    }

    @Override
    public void update(Agent a) {
        jdbc.update("INSERT INTO agent " + COLUMNS + VALUES + """
                 ON CONFLICT (company_id, id) DO UPDATE SET name = EXCLUDED.name, avatar = EXCLUDED.avatar,
                  character_key = EXCLUDED.character_key, persona = EXCLUDED.persona, model = EXCLUDED.model,
                  status = EXCLUDED.status, owner = EXCLUDED.owner, kind = EXCLUDED.kind,
                  updated_at = EXCLUDED.updated_at, tier = EXCLUDED.tier
                """, params(a));
    }

    private Object[] params(Agent a) {
        return new Object[]{
                TenantSchema.company(), a.id(), nn(a.name()), nn(a.avatar()), nn(a.character()), nn(a.persona()),
                nn(a.model()), a.status().name(), nn(a.owner()), a.kind().name(), PgTime.ts(a.createdAt()),
                PgTime.ts(a.updatedAt()), nn(a.tier())};
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
