package com.superagent.storage.jdbc;

import com.superagent.core.requirement.RequirementTrailStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Which tasks were done for a requirement, its tags and its progress record, for any source. */
public class PgRequirementTrailStore implements RequirementTrailStore {

    private final JdbcTemplate jdbc;

    public PgRequirementTrailStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void linkTask(String taskId, String scopeId, String ref) {
        String company = TenantSchema.company();
        // A task serves several requirements, one row each; linking the same one again keeps its row and time.
        jdbc.update("INSERT INTO requirement_task (company_id, task_id, scope_id, req_ref, created_at) VALUES (?, ?, ?, ?, ?)"
                        + " ON CONFLICT DO NOTHING", company, taskId, scopeId, ref, PgTime.ts(Instant.now()));
    }

    @Override
    public List<TaskLink> requirementsOf(String taskId) {
        return jdbc.query("SELECT task_id, scope_id, req_ref FROM requirement_task"
                        + " WHERE company_id = ? AND task_id = ? ORDER BY created_at, req_ref",
                (rs, i) -> new TaskLink(rs.getString(1), rs.getString(2), rs.getString(3)), TenantSchema.company(), taskId);
    }

    @Override
    public List<String> tasks(String scopeId, String ref) {
        return jdbc.queryForList("SELECT task_id FROM requirement_task WHERE company_id = ? AND scope_id = ? AND req_ref = ?"
                + " ORDER BY created_at", String.class, TenantSchema.company(), scopeId, ref);
    }

    @Override
    public Map<String, List<String>> tasksByRequirement(String scopeId) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        jdbc.query("SELECT req_ref, task_id FROM requirement_task WHERE company_id = ? AND scope_id = ? ORDER BY created_at",
                rs -> {
                    out.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                }, TenantSchema.company(), scopeId);
        return out;
    }

    @Override
    public List<Tag> tags(String scopeId, String ref) {
        return jdbc.query("SELECT tag, by_person FROM requirement_tag WHERE company_id = ? AND scope_id = ? AND req_ref = ?"
                + " ORDER BY position", (rs, i) -> new Tag(rs.getString(1), rs.getBoolean(2)),
                TenantSchema.company(), scopeId, ref);
    }

    @Override
    public Map<String, List<Tag>> tagsByRequirement(String scopeId) {
        Map<String, List<Tag>> out = new LinkedHashMap<>();
        jdbc.query("SELECT req_ref, tag, by_person FROM requirement_tag WHERE company_id = ? AND scope_id = ?"
                + " ORDER BY position", rs -> {
                    out.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(new Tag(rs.getString(2), rs.getBoolean(3)));
                }, TenantSchema.company(), scopeId);
        return out;
    }

    @Override
    public void setTags(String scopeId, String ref, List<Tag> tags) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM requirement_tag WHERE company_id = ? AND scope_id = ? AND req_ref = ?", company, scopeId, ref);
        java.sql.Timestamp ts = PgTime.ts(Instant.now());
        for (int i = 0; i < tags.size(); i++) {
            jdbc.update("INSERT INTO requirement_tag (company_id, scope_id, req_ref, tag, by_person, position, created_at)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?)", company, scopeId, ref, tags.get(i).tag(), tags.get(i).byPerson(), i, ts);
        }
    }

    @Override
    public void repoint(String scopeId, String fromRef, String toRef) {
        String company = TenantSchema.company();
        jdbc.update("UPDATE requirement_task SET req_ref = ? WHERE company_id = ? AND scope_id = ? AND req_ref = ?",
                toRef, company, scopeId, fromRef);
        jdbc.update("UPDATE requirement_event SET req_ref = ? WHERE company_id = ? AND scope_id = ? AND req_ref = ?",
                toRef, company, scopeId, fromRef);
        // A tag both refs carry would collide on the primary key: keep the target's, drop the source's leftover.
        for (String tag : jdbc.queryForList("SELECT tag FROM requirement_tag WHERE company_id = ? AND scope_id = ? AND req_ref = ?",
                String.class, company, scopeId, toRef)) {
            jdbc.update("DELETE FROM requirement_tag WHERE company_id = ? AND scope_id = ? AND req_ref = ? AND tag = ?",
                    company, scopeId, fromRef, tag);
        }
        jdbc.update("UPDATE requirement_tag SET req_ref = ? WHERE company_id = ? AND scope_id = ? AND req_ref = ?",
                toRef, company, scopeId, fromRef);
    }

    @Override
    public void append(Event e) {
        jdbc.update("INSERT INTO requirement_event (company_id, id, scope_id, req_ref, action, detail, reason, task_id, actor, at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", TenantSchema.company(), e.id(), e.scopeId(), e.ref(), e.action(),
                e.detail(), e.reason(), e.taskId(), e.actor(), PgTime.ts(e.at()));
    }

    @Override
    public List<Event> events(String scopeId, String ref) {
        return jdbc.query("SELECT id, scope_id, req_ref, action, detail, reason, task_id, actor, at FROM requirement_event"
                        + " WHERE company_id = ? AND scope_id = ? AND req_ref = ? ORDER BY at, id",
                (rs, i) -> new Event(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), PgTime.instant(rs, "at")),
                TenantSchema.company(), scopeId, ref);
    }
}
