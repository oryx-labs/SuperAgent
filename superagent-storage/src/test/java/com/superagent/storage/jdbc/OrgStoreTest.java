package com.superagent.storage.jdbc;

import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Department tree and memberships on PostgreSQL, including another company's view. */
@ExtendWith(InCompany.class)
class OrgStoreTest {

    private static PgOrgStore store() {
        return new PgOrgStore(PgTestDb.fresh("org"));
    }

    @Test
    void keepsDepartmentTreeAndMemberships() {
        PgOrgStore store = store();
        Instant now = Instant.now();
        store.saveDepartment(Department.manual("root", "技术中心", null, 10, "alice", now));
        store.saveDepartment(Department.manual("be", "后端组", "root", 10, null, now));
        assertThat(store.departments()).extracting(Department::name).containsExactlyInAnyOrder("技术中心", "后端组");
        assertThat(store.department("be")).get().extracting(Department::parentId).isEqualTo("root");

        store.saveDepartment(new Department("root", "manual", "root", "技术中心（改名）", null, 20, null, now, now));
        assertThat(store.department("root")).get().extracting(Department::name).isEqualTo("技术中心（改名）");

        store.setMemberships("bob", List.of(new DepartmentMember("bob", "be", true, "工程师"),
                new DepartmentMember("bob", "root", false, "工程师")));
        assertThat(store.memberships()).extracting(DepartmentMember::departmentId).containsExactlyInAnyOrder("be", "root");
        assertThat(store.hasMembers("be")).isTrue();
        assertThat(store.hasMembers("other")).isFalse();

        store.setMemberships("bob", List.of(new DepartmentMember("bob", "root", true, "工程师")));
        assertThat(store.memberships()).hasSize(1);
        assertThat(store.hasMembers("be")).isFalse();

        store.deleteDepartment("be");
        assertThat(store.department("be")).isEmpty();
    }

    @Test
    void anotherCompanySeesAndChangesNothing() {
        PgOrgStore store = store();
        Instant now = Instant.now();
        store.saveDepartment(Department.manual("root", "技术中心", null, 10, null, now));
        store.setMemberships("bob", List.of(new DepartmentMember("bob", "root", true, null)));
        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.departments()).isEmpty();
            assertThat(store.memberships()).isEmpty();
            assertThat(store.department("root")).isEmpty();
            store.deleteDepartment("root");
            store.setMemberships("bob", List.of());
        });
        assertThat(store.departments()).hasSize(1);
        assertThat(store.memberships()).hasSize(1);

        // The same external id is fine in another company; the unique key is per company.
        TenantContext.run(InCompany.OTHER, () ->
                store.saveDepartment(Department.manual("root", "市场部", null, 10, null, now)));
        assertThat(store.department("root")).get().extracting(Department::name).isEqualTo("技术中心");
    }
}
