package com.superagent.storage.jdbc;

import com.superagent.core.project.ProjectDepartmentStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** MySQL project departments ({@code project_department}): which departments may read a project. */
public class MysqlProjectDepartmentStore implements ProjectDepartmentStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS project_department (
              company_id    VARCHAR(64) NOT NULL,
              project_id    VARCHAR(64) NOT NULL,
              department_id VARCHAR(64) NOT NULL,
              PRIMARY KEY (company_id, project_id, department_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final JdbcTemplate jdbc;

    public MysqlProjectDepartmentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
    }

    @Override
    public List<String> list(String projectId) {
        return jdbc.queryForList("SELECT department_id FROM project_department WHERE company_id = ? AND project_id = ?"
                        + " ORDER BY department_id", String.class, TenantSchema.company(), projectId);
    }

    @Override
    public Map<String, List<String>> all() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        jdbc.query("SELECT project_id, department_id FROM project_department WHERE company_id = ?"
                + " ORDER BY project_id, department_id", rs -> {
            out.computeIfAbsent(rs.getString("project_id"), k -> new ArrayList<>()).add(rs.getString("department_id"));
        }, TenantSchema.company());
        return out;
    }

    @Override
    public void save(String projectId, List<String> departmentIds) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM project_department WHERE company_id = ? AND project_id = ?", company, projectId);
        for (String departmentId : departmentIds) {
            jdbc.update("INSERT INTO project_department (company_id, project_id, department_id) VALUES (?, ?, ?)",
                    company, projectId, departmentId);
        }
    }

    @Override
    public void deleteByProject(String projectId) {
        jdbc.update("DELETE FROM project_department WHERE company_id = ? AND project_id = ?",
                TenantSchema.company(), projectId);
    }
}
