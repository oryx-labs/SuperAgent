package com.superagent.storage.jdbc;

import com.superagent.core.glossary.GlossaryStore;
import com.superagent.core.glossary.GlossaryTerm;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Glossary terms: a company's own (no project) and each project's. */
public class PgGlossaryStore implements GlossaryStore {

    private final JdbcTemplate jdbc;

    public PgGlossaryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<GlossaryTerm> mapper = (rs, n) -> new GlossaryTerm(rs.getString("id"), rs.getString("project_id"),
            rs.getString("term"), aliases(rs.getString("aliases")), rs.getString("category"), rs.getString("source"),
            rs.getString("source_ref"), rs.getString("created_by"), PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"));

    @Override
    public List<GlossaryTerm> list(String projectId) {
        return projectId == null
                ? jdbc.query("SELECT * FROM glossary_term WHERE company_id = ? AND project_id IS NULL ORDER BY term", mapper,
                TenantSchema.company())
                : jdbc.query("SELECT * FROM glossary_term WHERE company_id = ? AND project_id = ? ORDER BY term", mapper,
                TenantSchema.company(), projectId);
    }

    @Override
    public Optional<GlossaryTerm> find(String id) {
        return jdbc.query("SELECT * FROM glossary_term WHERE company_id = ? AND id = ?", mapper, TenantSchema.company(), id)
                .stream().findFirst();
    }

    @Override
    public void save(GlossaryTerm t) {
        jdbc.update("INSERT INTO glossary_term (company_id, id, project_id, term, aliases, category, source, source_ref,"
                        + " created_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, id) DO UPDATE SET project_id = EXCLUDED.project_id,"
                        + " term = EXCLUDED.term, aliases = EXCLUDED.aliases, category = EXCLUDED.category,"
                        + " source = EXCLUDED.source, source_ref = EXCLUDED.source_ref, created_by = EXCLUDED.created_by,"
                        + " created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), t.id(), t.projectId(), t.term(), lines(t.aliases()), t.category(), t.source(),
                t.sourceRef(), t.createdBy(), PgTime.ts(t.createdAt()), PgTime.ts(t.updatedAt()));
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM glossary_term WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    /** One alias a line (an alias never holds a line break: the service strips them). */
    private static String lines(List<String> aliases) {
        return aliases == null || aliases.isEmpty() ? null : String.join("\n", aliases);
    }

    private static List<String> aliases(String raw) {
        return raw == null || raw.isBlank() ? List.of() : List.of(raw.split("\n"));
    }

}
