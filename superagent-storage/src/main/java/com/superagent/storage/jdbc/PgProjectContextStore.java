package com.superagent.storage.jdbc;

import com.superagent.core.project.ProjectBrief;
import com.superagent.core.project.ProjectContextStore;
import com.superagent.core.project.ProjectRepo;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** project repositories and briefs: schema in Flyway, upsert via ON CONFLICT. */
public class PgProjectContextStore implements ProjectContextStore {

    private final JdbcTemplate jdbc;

    public PgProjectContextStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<ProjectRepo> repoMapper = (rs, n) -> new ProjectRepo(rs.getString("id"), rs.getString("project_id"),
            rs.getString("name"), rs.getString("location"), rs.getString("default_branch"), rs.getString("delivery"),
            rs.getString("purpose"), rs.getInt("position"), PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"), rs.getString("updated_by"), rs.getString("agent_id"),
            rs.getString("session_id"), rs.getString("task_id"), rs.getString("merge_role"));

    private final RowMapper<ProjectBrief> briefMapper = (rs, n) -> new ProjectBrief(rs.getString("project_id"),
            rs.getString("goal"), rs.getString("background"), rs.getString("norms"), rs.getString("glossary"),
            rs.getString("updated_by"), PgTime.instant(rs, "updated_at"), rs.getString("agent_id"),
            rs.getString("session_id"), rs.getString("task_id"));

    @Override
    public List<ProjectRepo> repos(String projectId) {
        return jdbc.query("SELECT * FROM project_repo WHERE company_id = ? AND project_id = ? ORDER BY position, created_at",
                repoMapper, TenantSchema.company(), projectId);
    }

    @Override
    public void saveRepo(ProjectRepo r) {
        jdbc.update("INSERT INTO project_repo (company_id, id, project_id, name, location, default_branch, delivery, "
                        + "purpose, position, created_at, updated_at, updated_by, agent_id, session_id, task_id, "
                        + "merge_role) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, "
                        + "id) DO UPDATE SET project_id = EXCLUDED.project_id, name = EXCLUDED.name, location = "
                        + "EXCLUDED.location, default_branch = EXCLUDED.default_branch, delivery = EXCLUDED.delivery, "
                        + "purpose = EXCLUDED.purpose, position = EXCLUDED.position, created_at = EXCLUDED.created_at, "
                        + "updated_at = EXCLUDED.updated_at, updated_by = EXCLUDED.updated_by, agent_id = "
                        + "EXCLUDED.agent_id, session_id = EXCLUDED.session_id, task_id = EXCLUDED.task_id, merge_role = "
                        + "EXCLUDED.merge_role",
                TenantSchema.company(), r.id(), r.projectId(), r.name(), r.location(), r.defaultBranch(), r.delivery(),
                r.purpose(), r.position(), PgTime.ts(r.createdAt()), PgTime.ts(r.updatedAt()), r.updatedBy(), r.agentId(), r.sessionId(),
                r.taskId(), r.mergeRole());
    }

    @Override
    public void deleteRepo(String projectId, String repoId) {
        jdbc.update("DELETE FROM project_repo WHERE company_id = ? AND project_id = ? AND id = ?",
                TenantSchema.company(), projectId, repoId);
    }

    @Override
    public Optional<ProjectBrief> brief(String projectId) {
        return jdbc.query("SELECT * FROM project_brief WHERE company_id = ? AND project_id = ?", briefMapper,
                TenantSchema.company(), projectId).stream().findFirst();
    }

    @Override
    public void saveBrief(ProjectBrief b) {
        jdbc.update("INSERT INTO project_brief (company_id, project_id, goal, background, norms, glossary, "
                        + "updated_by, updated_at, agent_id, session_id, task_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (company_id, project_id) DO UPDATE SET goal = EXCLUDED.goal, background = "
                        + "EXCLUDED.background, norms = EXCLUDED.norms, glossary = EXCLUDED.glossary, updated_by = "
                        + "EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at, agent_id = EXCLUDED.agent_id, session_id "
                        + "= EXCLUDED.session_id, task_id = EXCLUDED.task_id", TenantSchema.company(),
                b.projectId(), b.goal(), b.background(), b.norms(), b.glossary(), b.updatedBy(), PgTime.ts(b.updatedAt()),
                b.agentId(), b.sessionId(), b.taskId());
    }
}
