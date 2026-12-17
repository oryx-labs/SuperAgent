package com.superagent.storage.jdbc;

import com.superagent.core.file.ProjectFolder;
import com.superagent.core.file.ProjectFolderStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** project folders and file mounts: schema in Flyway, upsert via ON CONFLICT. */
public class PgProjectFolderStore implements ProjectFolderStore {

    private final JdbcTemplate jdbc;

    public PgProjectFolderStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ProjectFolder> mapper = (rs, n) -> {
        String parent = rs.getString("parent_id");
        return new ProjectFolder(rs.getString("id"), rs.getString("project_id"), rs.getString("name"),
                parent == null || parent.isEmpty() ? null : parent, rs.getBoolean("deleted"),
                PgTime.instant(rs, "created_at"),
                PgTime.instant(rs, "updated_at"));
    };

    @Override
    public void save(ProjectFolder f) {
        jdbc.update("INSERT INTO project_folder (company_id, id, project_id, name, parent_id, deleted, created_at, "
                        + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, id) DO UPDATE SET "
                        + "project_id = EXCLUDED.project_id, name = EXCLUDED.name, parent_id = EXCLUDED.parent_id, deleted "
                        + "= EXCLUDED.deleted, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at", TenantSchema.company(), f.id(), f.projectId(), f.name(),
                f.parentId() == null ? "" : f.parentId(), f.deleted(), PgTime.ts(f.createdAt()), PgTime.ts(f.updatedAt()));
    }

    @Override
    public Optional<ProjectFolder> find(String id) {
        return jdbc.query("SELECT * FROM project_folder WHERE company_id = ? AND id = ? AND NOT deleted", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public List<ProjectFolder> list(String projectId) {
        return jdbc.query("SELECT * FROM project_folder WHERE company_id = ? AND project_id = ? AND NOT deleted ORDER BY name",
                mapper, TenantSchema.company(), projectId);
    }

    @Override
    public Map<String, String> placements(String projectId) {
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT file_id, folder_id FROM project_file_placement WHERE company_id = ? AND project_id = ? ORDER BY updated_at DESC",
                rs -> { out.put(rs.getString("file_id"), rs.getString("folder_id")); }, TenantSchema.company(), projectId);
        return out;
    }

    @Override
    public List<String> projectsOfFile(String fileId) {
        return jdbc.queryForList("SELECT project_id FROM project_file_placement WHERE company_id = ? AND file_id = ?",
                String.class, TenantSchema.company(), fileId);
    }

    @Override
    public void place(String projectId, String fileId, String folderId, String by) {
        jdbc.update("INSERT INTO project_file_placement (company_id, project_id, file_id, folder_id, placed_by, "
                        + "updated_at) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, project_id, file_id) DO UPDATE "
                        + "SET folder_id = EXCLUDED.folder_id, placed_by = EXCLUDED.placed_by, updated_at = "
                        + "EXCLUDED.updated_at", TenantSchema.company(), projectId, fileId,
                folderId == null ? "" : folderId, by, PgTime.ts(Instant.now()));
    }

    @Override
    public void unplace(String projectId, String fileId) {
        jdbc.update("DELETE FROM project_file_placement WHERE company_id = ? AND project_id = ? AND file_id = ?",
                TenantSchema.company(), projectId, fileId);
    }

}
