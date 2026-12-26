package com.superagent.platform.org;

import com.superagent.api.org.OrgMemberDto;
import com.superagent.api.org.OrgOverviewDto;
import com.superagent.api.org.OrgRequests;
import com.superagent.core.error.ConflictException;
import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The organisation rules: one primary department, manager wiring, the tree, and the read-only auto mode. */
class OrgServiceTest {

    private final FakeOrg store = new FakeOrg();
    private final FakeUsers users = new FakeUsers();
    private final Map<String, String> settings = new HashMap<>();
    private OrgService org;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        users.save(new User("alice", "alice", "Alice", Set.of("ADMIN"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));
        users.save(new User("bob", "bob", "Bob", Set.of("USER"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));
        org = new OrgService(store, users, new FakeSettings(settings));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void buildsATreeAndPlacesPeopleInSeveralDepartments() {
        String root = org.createDepartment(new OrgRequests.SaveDepartment("技术中心", null, null, null)).id();
        String backend = org.createDepartment(new OrgRequests.SaveDepartment("后端组", root, null, null)).id();
        String market = org.createDepartment(new OrgRequests.SaveDepartment("市场部", null, null, null)).id();

        OrgMemberDto bob = org.updateMember("bob", new OrgRequests.SaveMember(List.of(backend, market), backend,
                "工程师", "alice", null));
        assertThat(bob.departments()).extracting(OrgMemberDto.Department::departmentId).containsExactly(backend, market);
        assertThat(bob.departments().get(0).primary()).isTrue();
        assertThat(bob.title()).isEqualTo("工程师");
        assertThat(users.findById("bob")).get().extracting(User::managerUserId).isEqualTo("alice");
        assertThat(org.managers()).containsEntry("bob", "alice");
        assertThat(org.departmentPaths("bob")).containsExactly("技术中心/后端组", "市场部");

        OrgOverviewDto overview = org.overview();
        assertThat(overview.autoSync()).isFalse();
        assertThat(overview.departments()).hasSize(2); // two roots, the child nested
        assertThat(overview.departments().get(0).children()).hasSize(1);
        assertThat(overview.departments().get(0).memberCount()).isEqualTo(1); // bob in the subtree
        assertThat(overview.members()).extracting(OrgMemberDto::userId).containsExactly("alice", "bob");

        assertThat(org.members("unassigned")).extracting(OrgMemberDto::userId).containsExactly("alice");
        assertThat(org.members(root)).extracting(OrgMemberDto::userId).containsExactly("bob");
    }

    @Test
    void refusesBadPlacementsAndDeletesOnlyEmptyDepartments() {
        String root = org.createDepartment(new OrgRequests.SaveDepartment("技术中心", null, null, null)).id();
        String backend = org.createDepartment(new OrgRequests.SaveDepartment("后端组", root, null, null)).id();
        org.updateMember("bob", new OrgRequests.SaveMember(List.of(backend), backend, null, null, null));

        assertThatThrownBy(() -> org.updateMember("bob", new OrgRequests.SaveMember(List.of(backend), root, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class); // primary outside their departments
        assertThatThrownBy(() -> org.updateMember("bob", new OrgRequests.SaveMember(List.of("nope"), "nope", null, null, null)))
                .isInstanceOf(com.superagent.core.error.NotFoundException.class);
        assertThatThrownBy(() -> org.deleteDepartment(root)).isInstanceOf(ConflictException.class); // has a child
        assertThatThrownBy(() -> org.deleteDepartment(backend)).isInstanceOf(ConflictException.class); // has a member

        org.updateMember("bob", new OrgRequests.SaveMember(List.of(), null, null, "", null));
        assertThat(org.members("unassigned")).extracting(OrgMemberDto::userId).containsExactly("alice", "bob");
        assertThat(users.findById("bob")).get().extracting(User::managerUserId).isNull();
    }

    @Test
    void autoSyncMakesThePageReadOnly() {
        settings.put(OrgService.SYNC_MODE, "auto");
        assertThat(org.overview().autoSync()).isTrue();
        assertThatThrownBy(() -> org.createDepartment(new OrgRequests.SaveDepartment("技术中心", null, null, null)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> org.updateMember("bob", new OrgRequests.SaveMember(List.of(), null, null, null, null)))
                .isInstanceOf(ConflictException.class);
        assertThat(store.departments()).isEmpty();
    }

    @Test
    void administratorsManageAdministratorsButTheCompanyKeepsOne() {
        String dept = org.createDepartment(new OrgRequests.SaveDepartment("技术中心", null, null, null)).id();
        users.save(new User("carol", "carol", "Carol", Set.of("ADMIN"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));
        users.save(new User("erin", "erin", "Erin", Set.of("USER"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));

        // any administrator grants the role and edits another administrator
        org.updateMember("bob", new OrgRequests.SaveMember(List.of(dept), dept, null, null, List.of("ADMIN")), "carol");
        assertThat(users.findById("bob").orElseThrow().roles()).contains("ADMIN");
        org.updateMember("alice", new OrgRequests.SaveMember(List.of(dept), dept, "负责人", null, null), "carol");
        assertThat(users.findById("alice").orElseThrow().managerUserId()).isNull();
        org.updateMember("bob", new OrgRequests.SaveMember(List.of(dept), dept, null, null, List.of("USER")), "carol");
        assertThat(users.findById("bob").orElseThrow().roles()).doesNotContain("ADMIN");

        // an administrator can step down while another remains; the last one cannot
        org.updateMember("alice", new OrgRequests.SaveMember(List.of(dept), dept, null, null, List.of("USER")), "carol");
        assertThat(users.findById("alice").orElseThrow().roles()).doesNotContain("ADMIN");
        assertThatThrownBy(() -> org.updateMember("carol",
                new OrgRequests.SaveMember(List.of(dept), dept, null, null, List.of("USER")), "carol"))
                .isInstanceOf(ConflictException.class).hasMessageContaining("administrator");

        // ordinary members are managed as before
        org.updateMember("erin", new OrgRequests.SaveMember(List.of(dept), dept, "工程师", null, null), "carol");
    }

    // ---- in-memory stores ----

    private static final class FakeOrg implements OrgStore {
        final Map<String, Department> rows = new LinkedHashMap<>();
        final List<DepartmentMember> members = new ArrayList<>();

        @Override public List<Department> departments() { return List.copyOf(rows.values()); }
        @Override public Optional<Department> department(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Department saveDepartment(Department d) { rows.put(d.id(), d); return d; }
        @Override public void deleteDepartment(String id) { rows.remove(id); }
        @Override public List<DepartmentMember> memberships() { return List.copyOf(members); }
        @Override public void setMemberships(String userId, List<DepartmentMember> memberships) {
            members.removeIf(m -> m.userId().equals(userId));
            members.addAll(memberships);
        }
        @Override public boolean hasMembers(String departmentId) {
            return members.stream().anyMatch(m -> m.departmentId().equals(departmentId));
        }
    }

    private static final class FakeUsers implements UserStore {
        final Map<String, User> rows = new LinkedHashMap<>();
        @Override public List<User> listUsers() { return List.copyOf(rows.values()); }
        @Override public Optional<User> findById(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<User> findByUsername(String username) {
            return rows.values().stream().filter(u -> u.username().equals(username)).findFirst();
        }
        @Override public Optional<User> findByPhone(String phone) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String externalId) { return Optional.empty(); }
        @Override public User save(User user) { rows.put(user.id(), user); return user; }
        @Override public void delete(String id) { rows.remove(id); }
    }

    private record FakeSettings(Map<String, String> values) implements SystemSettingStore {
        @Override public Map<String, String> all() { return Map.copyOf(values); }
        @Override public void put(String key, String value) { values.put(key, value); }
    }
}
