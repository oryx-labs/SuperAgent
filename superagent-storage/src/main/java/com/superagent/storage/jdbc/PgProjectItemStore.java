package com.superagent.storage.jdbc;

import com.superagent.core.project.ProjectItemKind;
import com.superagent.core.project.ProjectItemStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Which project an item belongs to ({@code project_item}), keyed by kind and item id, so an item is in at most one
 * project. Taking it out keeps the row with an empty project id.
 */
public class PgProjectItemStore implements ProjectItemStore {

    private final JdbcTemplate jdbc;

    public PgProjectItemStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void assign(ProjectItemKind kind, String itemId, String projectId) {
        write(kind, itemId, projectId == null ? "" : projectId);
    }

    @Override
    public void unassign(ProjectItemKind kind, String itemId) {
        write(kind, itemId, "");
    }

    private void write(ProjectItemKind kind, String itemId, String projectId) {
        jdbc.update("""
                INSERT INTO project_item (company_id, kind, item_id, project_id, updated_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (company_id, kind, item_id) DO UPDATE
                  SET project_id = EXCLUDED.project_id, updated_at = EXCLUDED.updated_at
                """, TenantSchema.company(), kind.name(), itemId, projectId, PgTime.ts(Instant.now()));
    }

    @Override
    public Optional<String> projectOf(ProjectItemKind kind, String itemId) {
        return jdbc.query("SELECT project_id FROM project_item WHERE company_id = ? AND kind = ? AND item_id = ?",
                        (rs, n) -> rs.getString("project_id"), TenantSchema.company(), kind.name(), itemId).stream()
                .filter(p -> p != null && !p.isEmpty()).findFirst();
    }

    @Override
    public List<String> items(ProjectItemKind kind, String projectId) {
        return jdbc.query("SELECT item_id FROM project_item WHERE company_id = ? AND kind = ? AND project_id = ? "
                        + "ORDER BY updated_at DESC",
                (rs, n) -> rs.getString("item_id"), TenantSchema.company(), kind.name(), projectId);
    }

    @Override
    public Map<String, String> projectsOfKind(ProjectItemKind kind) {
        Map<String, String> out = new HashMap<>();
        jdbc.query("SELECT item_id, project_id FROM project_item "
                        + "WHERE company_id = ? AND kind = ? AND project_id IS NOT NULL AND project_id <> ''",
                rs -> {
                    out.put(rs.getString("item_id"), rs.getString("project_id"));
                }, TenantSchema.company(), kind.name());
        return out;
    }
}
