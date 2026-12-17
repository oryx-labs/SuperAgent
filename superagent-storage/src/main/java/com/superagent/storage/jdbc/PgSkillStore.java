package com.superagent.storage.jdbc;

import com.superagent.core.skill.Skill;
import com.superagent.core.skill.SkillStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Skills and their bindings. Bindings are one row per owner holding the comma-separated skill ids (ids are UUIDs,
 * so no escaping), which keeps "replace the whole list" a single upsert.
 */
public class PgSkillStore implements SkillStore {

    private static final String COLUMNS =
            "(company_id, id, name, description, category, content, space, enabled, deleted, created_by, updated_by, created_at, updated_at)";

    private final JdbcTemplate jdbc;

    public PgSkillStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Skill> mapper = (rs, n) -> new Skill(
            rs.getString("id"), rs.getString("name"), emptyToNull(rs.getString("description")),
            emptyToNull(rs.getString("category")), nn(rs.getString("content")), emptyToNull(rs.getString("space")),
            rs.getBoolean("enabled"), rs.getBoolean("deleted"),
            emptyToNull(rs.getString("created_by")), emptyToNull(rs.getString("updated_by")),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    private Object[] params(Skill s) {
        return new Object[]{TenantSchema.company(), s.id(), nn(s.name()), nn(s.description()), nn(s.category()), nn(s.content()),
                nn(s.space()), s.enabled(), s.deleted(), nn(s.createdBy()), nn(s.updatedBy()),
                PgTime.ts(s.createdAt()), PgTime.ts(s.updatedAt())};
    }

    @Override
    public List<Skill> list() {
        return jdbc.query("SELECT * FROM skill WHERE company_id = ? ORDER BY name", mapper, TenantSchema.company());
    }

    @Override
    public Optional<Skill> find(String id) {
        return jdbc.query("SELECT * FROM skill WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<List<String>> binding(String ownerType, String ownerId) {
        return jdbc.query("SELECT skill_ids FROM skill_binding WHERE company_id = ? AND owner_type = ? AND owner_id = ?",
                        (rs, n) -> nn(rs.getString("skill_ids")), TenantSchema.company(), ownerType, ownerId)
                .stream().findFirst()
                .map(csv -> csv.isEmpty() ? List.of() : Arrays.stream(csv.split(",")).toList());
    }

    private static String csv(List<String> ids) {
        return String.join(",", ids);
    }

    @Override
    public void save(Skill s) {
        jdbc.update("INSERT INTO skill " + COLUMNS + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT"
                + " (company_id, id) DO UPDATE SET name = EXCLUDED.name, description = EXCLUDED.description,"
                + " category = EXCLUDED.category, content = EXCLUDED.content, space = EXCLUDED.space,"
                + " enabled = EXCLUDED.enabled, deleted = EXCLUDED.deleted, updated_by = EXCLUDED.updated_by,"
                + " updated_at = EXCLUDED.updated_at", params(s));
    }

    @Override
    public void bind(String ownerType, String ownerId, List<String> skillIds) {
        jdbc.update("INSERT INTO skill_binding (company_id, owner_type, owner_id, skill_ids, updated_at) VALUES (?, ?, ?, ?, ?)"
                        + " ON CONFLICT (company_id, owner_type, owner_id) DO UPDATE SET skill_ids = EXCLUDED.skill_ids,"
                        + " updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), ownerType, ownerId, csv(skillIds), PgTime.ts(Instant.now()));
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
