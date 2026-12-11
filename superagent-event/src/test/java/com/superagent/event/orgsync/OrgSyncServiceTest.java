package com.superagent.event.orgsync;

import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.org.OrgSyncRun;
import com.superagent.core.org.OrgSyncRunStore;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.platform.integration.IntegrationService;
import com.superagent.platform.org.OrgSuiteService;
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

/** What one directory sync does: create, match by phone, disable the missing, leave hand-kept data alone. */
class OrgSyncServiceTest {

    private final FakeOrg store = new FakeOrg();
    private final FakeUsers users = new FakeUsers();
    private final List<OrgSyncRun> runs = new ArrayList<>();
    private final Map<String, String> settings = new HashMap<>();
    private final Map<String, String> integrationValues = new HashMap<>();
    private DirectorySnapshot snapshot;
    private RuntimeException failure;
    private OrgSyncService sync;

    private final DirectoryClient client = new DirectoryClient() {
        @Override public String provider() { return IntegrationService.FEISHU; }
        @Override public DirectorySnapshot fetch(IntegrationService integrations) {
            if (failure != null) {
                throw failure;
            }
            return snapshot;
        }
    };

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        settings.put(OrgSuiteService.PROVIDER, "feishu");
        settings.put(OrgSuiteService.AUTO_SYNC, "true");
        OrgSuiteService suite = new OrgSuiteService(new FakeSettings(settings), null);
        OrgSyncRunStore runStore = new OrgSyncRunStore() {
            @Override public void save(OrgSyncRun run) { runs.add(run); }
            @Override public List<OrgSyncRun> recent(int limit) { return List.copyOf(runs); }
        };
        sync = new OrgSyncService(List.of(client), null, suite, store, users, runStore, new FakeSettings(settings));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void createsMissingAccountsAndDisablesTheOnesWhoLeft() {
        snapshot = new DirectorySnapshot(
                List.of(new DirectorySnapshot.Dept("d1", "R&D", null)),
                List.of(new DirectorySnapshot.Person("u1", "Ann", "13800000001", "Dev", List.of("d1"), null, true)));
        OrgSyncRun first = sync.sync();
        assertThat(first.status()).isEqualTo("ok");
        assertThat(first.added()).isEqualTo(1);
        User ann = users.listUsers().get(0);
        assertThat(ann.source()).isEqualTo(UserSource.DIRECTORY);
        assertThat(ann.enabled()).isTrue();
        assertThat(store.members).anyMatch(m -> m.userId().equals(ann.id()));
        assertThat(store.rows.values()).singleElement().satisfies(d -> assertThat(d.name()).isEqualTo("R&D"));
        assertThat(settings).containsEntry("org.sync.status", "ok").containsEntry(OrgSuiteService.SYNC_DISABLED, "0");

        snapshot = new DirectorySnapshot(List.of(), List.of());
        OrgSyncRun second = sync.sync();
        assertThat(second.disabled()).isEqualTo(1);
        assertThat(users.listUsers().get(0).enabled()).isFalse();
        assertThat(users.listUsers()).hasSize(1);
        assertThat(runs).hasSize(2);
    }

    @Test
    void matchesByPhoneAndLeavesHandKeptDataAlone() {
        User local = users.save(new User("local-1", "ann", "Ann", Set.of("ADMIN"), true, null, "+8613800000001",
                null, UserSource.LOCAL, Instant.now(), Instant.now(), false, "boss", null));
        users.save(new User("boss", "boss", "Boss", Set.of("MEMBER"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));
        store.rows.put("hand", Department.manual("hand", "Hand made", null, 0, null, Instant.now()));
        store.members.add(new DepartmentMember("local-1", "hand", true, null));
        snapshot = new DirectorySnapshot(
                List.of(new DirectorySnapshot.Dept("d1", "R&D", null)),
                List.of(new DirectorySnapshot.Person("u1", "Ann", "13800000001", null, List.of("d1"), "x9", true)));
        sync.sync();

        assertThat(users.listUsers()).hasSize(2);
        assertThat(users.findById("local-1").orElseThrow().managerUserId()).isEqualTo("boss");
        assertThat(store.rows).containsKey("hand");
        assertThat(store.members).anyMatch(m -> m.departmentId().equals("hand"))
                .anyMatch(m -> m.departmentId().equals(store.rows.values().stream()
                        .filter(d -> d.provider().equals("feishu")).findFirst().orElseThrow().id()));
    }

    @Test
    void aFailureIsLoggedAndNothingChanges() {
        failure = new IllegalStateException("contact API denied");
        OrgSyncRun run = sync.sync();
        assertThat(run.status()).isEqualTo("failed");
        assertThat(run.error()).contains("denied");
        assertThat(settings).containsEntry(OrgSuiteService.SYNC_STATUS, "failed")
                .containsEntry(OrgSuiteService.SYNC_ERROR, "contact API denied");
        assertThat(users.listUsers()).isEmpty();
        assertThat(sync.scheduled()).isTrue();
    }

    private record FakeSettings(Map<String, String> values) implements SystemSettingStore {
        @Override public Map<String, String> all() { return Map.copyOf(values); }
        @Override public void put(String key, String value) { values.put(key, value); }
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
