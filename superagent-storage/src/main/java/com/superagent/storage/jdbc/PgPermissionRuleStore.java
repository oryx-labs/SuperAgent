package com.superagent.storage.jdbc;

import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Built-in authorization rules of the current company. */
public class PgPermissionRuleStore implements PermissionRuleStore {

    private final JdbcTemplate jdbc;

    public PgPermissionRuleStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<PermissionRule> mapper = (rs, n) -> new PermissionRule(
            rs.getString("id"), rs.getString("company_id"), rs.getString("resource_type"), rs.getString("action"),
            rs.getString("resource_id"), rs.getString("subject_type"), rs.getString("subject_id"),
            rs.getString("effect"), emptyToNull(rs.getString("created_by")),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"), emptyToNull(rs.getString("condition_json")));

    @Override
    public List<PermissionRule> list() {
        return jdbc.query("SELECT * FROM permission_rule WHERE company_id = ? ORDER BY created_at, id", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<PermissionRule> find(String id) {
        return jdbc.query("SELECT * FROM permission_rule WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public PermissionRule save(PermissionRule r) {
        String company = TenantSchema.company();
        Instant now = Instant.now();
        Instant created = r.createdAt() == null ? now : r.createdAt();
        Instant updated = r.updatedAt() == null ? now : r.updatedAt();
        String action = r.action() == null || r.action().isBlank() ? PermissionRule.ANY_ACTION : r.action();
        String subjectId = r.subjectId() == null ? "" : r.subjectId();
        jdbc.update("""
                INSERT INTO permission_rule (company_id, id, resource_type, action, resource_id, subject_type,
                  subject_id, effect, created_by, created_at, updated_at, condition_json)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET resource_type = EXCLUDED.resource_type,
                  action = EXCLUDED.action, resource_id = EXCLUDED.resource_id,
                  subject_type = EXCLUDED.subject_type, subject_id = EXCLUDED.subject_id,
                  effect = EXCLUDED.effect, condition_json = EXCLUDED.condition_json,
                  updated_at = EXCLUDED.updated_at
                """,
                company, r.id(), r.resourceType(), action, r.resourceId(), r.subjectType(), subjectId, r.effect(),
                r.createdBy(), PgTime.ts(created), PgTime.ts(updated), emptyToNull(r.condition()));
        return new PermissionRule(r.id(), company, r.resourceType(), action, r.resourceId(), r.subjectType(),
                subjectId, r.effect(), r.createdBy(), created, updated, emptyToNull(r.condition()));
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM permission_rule WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
