package com.superagent.storage.jdbc;

import com.superagent.core.project.ProjectRepoPathStore;
import com.superagent.core.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Members' own checkouts of a project's repositories. */
public class JdbcProjectRepoPathStore implements ProjectRepoPathStore {

    private final JdbcTemplate jdbc;

    public JdbcProjectRepoPathStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, String> paths(String projectId, String user) {
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT repo_id, path FROM project_repo_path WHERE company_id = ? AND project_id = ? AND user_id = ?",
                rs -> {
                    out.put(rs.getString(1), rs.getString(2));
                }, TenantContext.require(), projectId, user);
        return out;
    }

    @Override
    public void set(String projectId, String repoId, String user, String path) {
        String company = TenantContext.require();
        if (path == null || path.isBlank()) {
            jdbc.update("DELETE FROM project_repo_path WHERE company_id = ? AND repo_id = ? AND user_id = ?",
                    company, repoId, user);
            return;
        }
        jdbc.update("INSERT INTO project_repo_path (company_id, project_id, repo_id, user_id, path, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, repo_id, user_id) DO UPDATE SET "
                + "project_id = EXCLUDED.project_id, path = EXCLUDED.path, updated_at = EXCLUDED.updated_at",
                company, projectId, repoId, user, path.strip(), PgTime.ts(Instant.now()));
    }
}
