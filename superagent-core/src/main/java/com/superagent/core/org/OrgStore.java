package com.superagent.core.org;

import java.util.List;
import java.util.Optional;

/**
 * The company's departments (a tree) and who belongs to each. Every read and write is within the current
 * company ({@link com.superagent.core.tenant.TenantContext}). The active backend is chosen in superagent-storage.
 */
public interface OrgStore {

    List<Department> departments();

    Optional<Department> department(String id);

    /** Inserts the department, or replaces the row with the same id. */
    Department saveDepartment(Department department);

    void deleteDepartment(String id);

    /** Every membership in the company. */
    List<DepartmentMember> memberships();

    /** Replaces one person's memberships: what is not passed is removed. */
    void setMemberships(String userId, List<DepartmentMember> memberships);

    boolean hasMembers(String departmentId);
}
