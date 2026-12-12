package com.superagent.platform.org;

import com.superagent.api.org.OrgPendingMemberDto;
import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.org.PendingMember;
import com.superagent.core.org.PendingMemberStore;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentity;
import com.superagent.core.user.UserIdentityStore;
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

/** People the directory added: what the page lists, and what activating them creates. */
class OrgPendingServiceTest {

    private final FakePending pending = new FakePending();
    private final FakeOrg store = new FakeOrg();
    private final FakeUsers users = new FakeUsers();
    private final FakeIdentities identities = new FakeIdentities();
    private final Map<String, String> settings = new HashMap<>();
    private OrgPendingService service;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        settings.put(OrgSuiteService.PROVIDER, "feishu");
        settings.put(OrgSuiteService.AUTO_SYNC, "true");
        OrgSuiteService suite = new OrgSuiteService(new FakeSettings(settings), null);
        service = new OrgPendingService(pending, store, users, suite, identities);
        store.saveDepartment(new Department("dept-1", "feishu", "d1", "R&D", null, 10, null,
                Instant.now(), Instant.now()));
        users.save(new User("manager-1", "feishu_u9", "Boss", Set.of("USER"), true, null, null, "feishu:u9",
                UserSource.DIRECTORY, Instant.now(), Instant.now()));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void listsWhatTheDirectoryAddedAndActivatesIt() {
        pending.save(new PendingMember("p1", "feishu", "u1", "Ann", "+8613800000001", "Dev", List.of("d1"), "u9",
                Instant.now(), Instant.now()));

        assertThat(service.list()).singleElement().satisfies(d -> {
            assertThat(d.name()).isEqualTo("Ann");
            assertThat(d.departments()).containsExactly("R&D");
            assertThat(d.manager()).isEqualTo("Boss");
        });

        assertThat(service.activate(List.of("p1"))).isEqualTo(1);
        User ann = users.listUsers().stream().filter(u -> "feishu:u1".equals(u.externalId())).findFirst().orElseThrow();
        assertThat(ann.enabled()).isTrue();
        assertThat(ann.source()).isEqualTo(UserSource.DIRECTORY);
        assertThat(ann.username()).isEqualTo("feishu_u1");
        assertThat(ann.phone()).isEqualTo("+8613800000001");
        assertThat(ann.managerUserId()).isEqualTo("manager-1");
        assertThat(store.members).singleElement().satisfies(m -> {
            assertThat(m.departmentId()).isEqualTo("dept-1");
            assertThat(m.primary()).isTrue();
            assertThat(m.title()).isEqualTo("Dev");
        });
        assertThat(identities.rows).singleElement().satisfies(i -> {
            assertThat(i.provider()).isEqualTo("feishu");
            assertThat(i.externalId()).isEqualTo("u1");
            assertThat(i.userId()).isEqualTo(ann.id());
        });
        assertThat(pending.list()).isEmpty();
        assertThat(service.list()).isEmpty(); // and the page's list follows
    }

    @Test
    void activatingEveryoneLeavesAnotherSuitesRowsAlone() {
        pending.save(new PendingMember("p1", "feishu", "u1", "Ann", null, null, List.of(), null,
                Instant.now(), Instant.now()));
        pending.save(new PendingMember("p2", "dingtalk", "u2", "Bo", null, null, List.of(), null,
                Instant.now(), Instant.now()));

        assertThat(service.list()).extracting(OrgPendingMemberDto::name).containsExactly("Ann");
        assertThat(service.activate(null)).isEqualTo(1);
        assertThat(pending.list()).extracting(PendingMember::id).containsExactly("p2");
        assertThat(users.listUsers()).extracting(User::displayName).containsExactly("Boss", "Ann");
    }

    private record FakeSettings(Map<String, String> values) implements SystemSettingStore {
        @Override public Map<String, String> all() { return Map.copyOf(values); }
        @Override public void put(String key, String value) { values.put(key, value); }
    }

    private static final class FakePending implements PendingMemberStore {
        final Map<String, PendingMember> rows = new LinkedHashMap<>();
        @Override public List<PendingMember> list() { return List.copyOf(rows.values()); }
        @Override public Optional<PendingMember> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<PendingMember> findByExternalId(String provider, String externalId) {
            return rows.values().stream()
                    .filter(p -> p.provider().equals(provider) && p.externalId().equals(externalId)).findFirst();
        }
        @Override public PendingMember save(PendingMember member) { rows.put(member.id(), member); return member; }
        @Override public void delete(String id) { rows.remove(id); }
        @Override public void deleteExceptProvider(String provider) {
            rows.values().removeIf(p -> !p.provider().equals(provider));
        }
    }

    private static final class FakeIdentities implements UserIdentityStore {
        final List<UserIdentity> rows = new ArrayList<>();
        @Override public List<UserIdentity> listByUser(String userId) {
            return rows.stream().filter(i -> i.userId().equals(userId)).toList();
        }
        @Override public Optional<UserIdentity> find(String provider, String externalId) {
            return rows.stream()
                    .filter(i -> i.provider().equals(provider) && i.externalId().equals(externalId)).findFirst();
        }
        @Override public void save(UserIdentity identity) { rows.add(identity); }
        @Override public boolean delete(String userId, String provider) {
            return rows.removeIf(i -> i.userId().equals(userId) && i.provider().equals(provider));
        }
        @Override public void deleteByUser(String userId) {
            rows.removeIf(i -> i.userId().equals(userId));
        }
    }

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
        @Override public Optional<User> findByPhone(String phone) {
            return rows.values().stream().filter(u -> phone.equals(u.phone())).findFirst();
        }
        @Override public Optional<User> findByExternalId(String externalId) {
            return rows.values().stream().filter(u -> externalId.equals(u.externalId())).findFirst();
        }
        @Override public User save(User user) { rows.put(user.id(), user); return user; }
        @Override public void delete(String id) { rows.remove(id); }
    }
}
