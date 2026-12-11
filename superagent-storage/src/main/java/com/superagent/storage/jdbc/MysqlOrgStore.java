package com.superagent.storage.jdbc;

import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * MySQL organisation store: {@code org_department} (the tree) and {@code org_member} (one row per person per
 * department). The path-style team tables it replaces are retired, not migrated: the tree is rebuilt here.
 */
public class MysqlOrgStore implements OrgStore {

    private static final List<String> SCHEMA = List.of(
            """
            CREATE TABLE IF NOT EXISTS org_department (
              company_id      VARCHAR(64)  NOT NULL,
              id              VARCHAR(64)  NOT NULL,
              provider        VARCHAR(32)  NOT NULL,
              external_id     VARCHAR(190) NOT NULL,
              name            VARCHAR(255) NOT NULL,
              parent_id       VARCHAR(64),
              sort_order      INT          NOT NULL DEFAULT 0,
              manager_user_id VARCHAR(64),
              created_at      DATETIME(3)  NOT NULL,
              updated_at      DATETIME(3)  NOT NULL,
              PRIMARY KEY (company_id, id),
              UNIQUE KEY uq_org_department_external (company_id, provider, external_id),
              KEY idx_org_department_parent (company_id, parent_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """,
            """
            CREATE TABLE IF NOT EXISTS org_member (
              company_id    VARCHAR(64)  NOT NULL,
              user_id       VARCHAR(64)  NOT NULL,
              department_id VARCHAR(64)  NOT NULL,
              is_primary    TINYINT(1)   NOT NULL DEFAULT 0,
              title         VARCHAR(120),
              updated_at    DATETIME(3)  NOT NULL,
              PRIMARY KEY (company_id, user_id, department_id),
              KEY idx_org_member_department (company_id, department_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """);

    private final JdbcTemplate jdbc;

    public MysqlOrgStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        for (String ddl : SCHEMA) {
            TenantSchema.create(jdbc, ddl);
        }
    }

    @Override
    public List<Department> departments() {
        return jdbc.query("SELECT * FROM org_department WHERE company_id = ? ORDER BY sort_order, name",
                (rs, n) -> new Department(rs.getString("id"), rs.getString("provider"), rs.getString("external_id"),
                        rs.getString("name"), rs.getString("parent_id"), rs.getInt("sort_order"),
                        rs.getString("manager_user_id"), instant(rs, "created_at"), instant(rs, "updated_at")),
                TenantSchema.company());
    }

    @Override
    public Optional<Department> department(String id) {
        return departments().stream().filter(d -> d.id().equals(id)).findFirst();
    }

    @Override
    public Department saveDepartment(Department d) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM org_department WHERE company_id = ? AND id = ?", company, d.id());
        jdbc.update("INSERT INTO org_department (company_id, id, provider, external_id, name, parent_id, sort_order, "
                        + "manager_user_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                company, d.id(), d.provider(), d.externalId(), d.name(), d.parentId(), d.sortOrder(),
                d.managerUserId(), utc(d.createdAt()), utc(d.updatedAt()));
        return d;
    }

    @Override
    public void deleteDepartment(String id) {
        jdbc.update("DELETE FROM org_department WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    @Override
    public List<DepartmentMember> memberships() {
        return jdbc.query("SELECT user_id, department_id, is_primary, title FROM org_member WHERE company_id = ? "
                        + "ORDER BY user_id, department_id",
                (rs, n) -> new DepartmentMember(rs.getString("user_id"), rs.getString("department_id"),
                        rs.getBoolean("is_primary"), rs.getString("title")),
                TenantSchema.company());
    }

    @Override
    public void setMemberships(String userId, List<DepartmentMember> memberships) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM org_member WHERE company_id = ? AND user_id = ?", company, userId);
        for (DepartmentMember m : memberships) {
            jdbc.update("INSERT INTO org_member (company_id, user_id, department_id, is_primary, title, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    company, userId, m.departmentId(), m.primary(), m.title(), utc(Instant.now()));
        }
    }

    @Override
    public boolean hasMembers(String departmentId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM org_member WHERE company_id = ? AND department_id = ?",
                Integer.class, TenantSchema.company(), departmentId);
        return n != null && n > 0;
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime ldt = rs.getObject(column, LocalDateTime.class);
        return ldt == null ? null : ldt.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
