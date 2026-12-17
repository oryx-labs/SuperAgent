package com.superagent.storage.jdbc;

import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The organisation: {@code org_department} (the tree) and {@code org_member} (one row per person per department).
 */
public class PgOrgStore implements OrgStore {

    private final JdbcTemplate jdbc;

    public PgOrgStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Department> departments() {
        return jdbc.query("SELECT * FROM org_department WHERE company_id = ? ORDER BY sort_order, name",
                (rs, n) -> new Department(rs.getString("id"), rs.getString("provider"), rs.getString("external_id"),
                        rs.getString("name"), rs.getString("parent_id"), rs.getInt("sort_order"),
                        rs.getString("manager_user_id"), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at")),
                TenantSchema.company());
    }

    @Override
    public Optional<Department> department(String id) {
        return departments().stream().filter(d -> d.id().equals(id)).findFirst();
    }

    @Override
    public Department saveDepartment(Department d) {
        String company = TenantSchema.company();
        jdbc.update("""
                INSERT INTO org_department (company_id, id, provider, external_id, name, parent_id, sort_order,
                  manager_user_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, id) DO UPDATE SET provider = EXCLUDED.provider,
                  external_id = EXCLUDED.external_id, name = EXCLUDED.name, parent_id = EXCLUDED.parent_id,
                  sort_order = EXCLUDED.sort_order, manager_user_id = EXCLUDED.manager_user_id,
                  created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at
                """,
                company, d.id(), d.provider(), d.externalId(), d.name(), d.parentId(), d.sortOrder(),
                d.managerUserId(), PgTime.ts(d.createdAt()), PgTime.ts(d.updatedAt()));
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
                    company, userId, m.departmentId(), m.primary(), m.title(), PgTime.ts(Instant.now()));
        }
    }

    @Override
    public boolean hasMembers(String departmentId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM org_member WHERE company_id = ? AND department_id = ?",
                Integer.class, TenantSchema.company(), departmentId);
        return n != null && n > 0;
    }

}
