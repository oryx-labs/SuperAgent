package com.superagent.storage.jdbc;

import com.superagent.core.requirement.RequirementScopeProposal;
import com.superagent.core.requirement.RequirementScopeProposalStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Optional;

/** Scope-change proposals ({@code requirement_scope_proposal}): one row per proposal, decided in place. */
public class PgRequirementScopeProposalStore implements RequirementScopeProposalStore {

    private final JdbcTemplate jdbc;

    public PgRequirementScopeProposalStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<RequirementScopeProposal> mapper = (rs, i) -> new RequirementScopeProposal(
            rs.getString("id"), rs.getString("scope_id"), rs.getString("req_ref"), rs.getString("title"),
            rs.getString("description"), rs.getString("reason"), rs.getString("status"), rs.getString("proposed_by"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "decided_at"), rs.getString("decided_by"),
            rs.getString("note"));

    @Override
    public void save(RequirementScopeProposal p) {
        jdbc.update("INSERT INTO requirement_scope_proposal (company_id, id, scope_id, req_ref, title, description,"
                        + " reason, status, proposed_by, created_at, decided_at, decided_by, note)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, id) DO UPDATE SET title = EXCLUDED.title,"
                        + " description = EXCLUDED.description, reason = EXCLUDED.reason, status = EXCLUDED.status,"
                        + " decided_at = EXCLUDED.decided_at, decided_by = EXCLUDED.decided_by, note = EXCLUDED.note",
                TenantSchema.company(), p.id(), p.scopeId(), p.ref(), p.title(), p.description(), p.reason(),
                p.status(), p.proposedBy() == null ? "" : p.proposedBy(), PgTime.ts(p.createdAt()),
                PgTime.ts(p.decidedAt()), p.decidedBy(), p.note());
    }

    @Override
    public Optional<RequirementScopeProposal> latest(String scopeId, String ref) {
        return jdbc.query("SELECT * FROM requirement_scope_proposal WHERE company_id = ? AND scope_id = ? AND req_ref = ?"
                        + " ORDER BY created_at DESC, id DESC LIMIT 1",
                mapper, TenantSchema.company(), scopeId, ref).stream().findFirst();
    }
}
