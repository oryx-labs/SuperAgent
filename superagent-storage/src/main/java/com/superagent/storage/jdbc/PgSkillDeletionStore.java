package com.superagent.storage.jdbc;

import com.superagent.core.skill.SkillDeletion;
import com.superagent.core.skill.SkillDeletionStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** A skill an agent asked to have removed, pending its owner's decision. */
public class PgSkillDeletionStore implements SkillDeletionStore {

    private static final String INSERT = "(company_id, id, skill_id, skill_name, agent_id, requester, session_id, message_id, status, "
            + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;

    public PgSkillDeletionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private Object[] params(SkillDeletion d) {
        return new Object[]{TenantSchema.company(), d.id(), d.skillId(), nn(d.skillName()), nn(d.agentId()), d.requester(),
                nn(d.sessionId()), nn(d.messageId()), d.status().name(), PgTime.ts(d.createdAt()), PgTime.ts(d.updatedAt())};
    }

    private final RowMapper<SkillDeletion> mapper = (rs, n) -> new SkillDeletion(rs.getString("id"), rs.getString("skill_id"),
            emptyToNull(rs.getString("skill_name")), emptyToNull(rs.getString("agent_id")), rs.getString("requester"),
            emptyToNull(rs.getString("session_id")), emptyToNull(rs.getString("message_id")),
            SkillDeletion.Status.valueOf(rs.getString("status")),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    @Override
    public Optional<SkillDeletion> find(String id) {
        return jdbc.query("SELECT * FROM skill_deletion WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public List<SkillDeletion> forAgent(String agentId) {
        return jdbc.query("SELECT * FROM skill_deletion WHERE company_id = ? AND agent_id = ? ORDER BY created_at DESC",
                mapper, TenantSchema.company(), agentId);
    }

    @Override
    public void save(SkillDeletion d) {
        jdbc.update("INSERT INTO skill_deletion " + INSERT + " ON CONFLICT (company_id, id) DO UPDATE SET"
                        + " skill_id = EXCLUDED.skill_id, skill_name = EXCLUDED.skill_name, agent_id = EXCLUDED.agent_id,"
                        + " requester = EXCLUDED.requester, session_id = EXCLUDED.session_id, message_id = EXCLUDED.message_id,"
                        + " status = EXCLUDED.status, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at",
                params(d));
    }

    private static String nn(String v) {
        return v == null ? "" : v;
    }

    private static String emptyToNull(String v) {
        return v == null || v.isEmpty() ? null : v;
    }
}
