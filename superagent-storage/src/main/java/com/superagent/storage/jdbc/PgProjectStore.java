package com.superagent.storage.jdbc;

import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectMember;
import com.superagent.core.project.ProjectMemberRole;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Projects ({@code project}) and who is in each ({@code project_member}); leaving a project keeps the row inactive. */
public class PgProjectStore implements ProjectStore {

    private final JdbcTemplate jdbc;

    public PgProjectStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<Project> projectMapper = (rs, n) -> new Project(rs.getString("id"), rs.getString("name"),
            blank(rs.getString("description")), rs.getString("owner"), ProjectStatus.valueOf(rs.getString("status")),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"), PgTime.instant(rs, "archived_at"));

    private final RowMapper<ProjectMember> memberMapper = (rs, n) -> new ProjectMember(rs.getString("project_id"),
            rs.getString("username"), blank(rs.getString("added_by")), rs.getBoolean("active"),
            PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"),
            ProjectMemberRole.valueOf(rs.getString("role")));

    @Override
    public Optional<Project> find(String id) {
        return jdbc.query("SELECT * FROM project WHERE company_id = ? AND id = ?", projectMapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public List<Project> list() {
        return jdbc.query("SELECT * FROM project WHERE company_id = ? ORDER BY updated_at DESC", projectMapper,
                TenantSchema.company());
    }

    @Override
    public void save(Project p) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO project (company_id, id, name, description, owner, status, created_at, updated_at, archived_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET name = EXCLUDED.name,
                  description = EXCLUDED.description, owner = EXCLUDED.owner, status = EXCLUDED.status,
                  created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at,
                  archived_at = EXCLUDED.archived_at
                """, TenantSchema.company(), p.id(), p.name(), blank(p.description()), p.owner(), p.status().name(),
                PgTime.ts(p.createdAt() == null ? now : p.createdAt()),
                PgTime.ts(p.updatedAt() == null ? now : p.updatedAt()), PgTime.ts(p.archivedAt()));
    }

    @Override
    public List<ProjectMember> members(String projectId) {
        return jdbc.query("SELECT * FROM project_member WHERE company_id = ? AND project_id = ? AND active "
                + "ORDER BY created_at", memberMapper, TenantSchema.company(), projectId);
    }

    @Override
    public List<String> projectsOf(String username) {
        return jdbc.query("SELECT project_id FROM project_member WHERE company_id = ? AND username = ? AND active",
                (rs, n) -> rs.getString("project_id"), TenantSchema.company(), username);
    }

    @Override
    public void saveMember(ProjectMember m) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO project_member (company_id, project_id, username, added_by, active, created_at, updated_at, role)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, project_id, username) DO UPDATE SET added_by = EXCLUDED.added_by,
                  active = EXCLUDED.active, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at,
                  role = EXCLUDED.role
                """, TenantSchema.company(), m.projectId(), m.username(), nn(m.addedBy()), m.active(),
                PgTime.ts(m.createdAt() == null ? now : m.createdAt()),
                PgTime.ts(m.updatedAt() == null ? now : m.updatedAt()), m.role().name());
    }

    private static String blank(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }
}
