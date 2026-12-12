package com.superagent.event.orgsync;

import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.org.OrgSyncRun;
import com.superagent.core.org.OrgSyncRunStore;
import com.superagent.core.org.PendingMember;
import com.superagent.core.org.PendingMemberStore;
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
    private final FakePending pendingRows = new FakePending();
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
        sync = new OrgSyncService(List.of(client), null, suite, store, users, runStore, pendingRows,
                new FakeSettings(settings));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void newPeopleWaitForActivationInsteadOfGettingAnAccount() {
        snapshot = new DirectorySnapshot(
                List.of(new DirectorySnapshot.Dept("d1", "R&D", null)),
                List.of(new DirectorySnapshot.Person("u1", "Ann", null, "13800000001", "Dev", List.of("d1"), null, true)));
        OrgSyncRun first = sync.sync();
        assertThat(first.status()).isEqualTo("ok");
        assertThat(first.added()).isEqualTo(1);
        assertThat(users.listUsers()).isEmpty(); // nobody may sign in until an administrator activates them
        assertThat(pendingRows.list()).singleElement().satisfies(p -> {
            assertThat(p.name()).isEqualTo("Ann");
            assertThat(p.phone()).isEqualTo("+8613800000001");
            assertThat(p.departmentExternalIds()).containsExactly("d1");
        });
        assertThat(store.rows.values()).singleElement().satisfies(d -> assertThat(d.name()).isEqualTo("R&D"));
        assertThat(settings).containsEntry("org.sync.status", "ok");

        sync.sync(); // still waiting, once
        assertThat(pendingRows.list()).hasSize(1);

        snapshot = new DirectorySnapshot(List.of(), List.of());
        sync.sync(); // left before anyone activated them
        assertThat(pendingRows.list()).isEmpty();
        assertThat(users.listUsers()).isEmpty();
        assertThat(runs).hasSize(3);
    }

    @Test
    void disablesPeopleWhoLeftTheDirectory() {
        users.save(new User("dir-1", "feishu_u1", "Ann", Set.of("USER"), true, null, null, "feishu:u1",
                UserSource.DIRECTORY, Instant.now(), Instant.now()));
        snapshot = new DirectorySnapshot(List.of(), List.of());

        OrgSyncRun run = sync.sync();

        assertThat(run.disabled()).isEqualTo(1);
        assertThat(users.listUsers().get(0).enabled()).isFalse();
        assertThat(users.listUsers()).hasSize(1);
    }

    @Test
    void matchesByEmailWhenTheDirectoryHasNoPhoneForThem() {
        users.save(new User("local-2", "ann", "Ann", Set.of("USER"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now(), false, null, null, "ann@acme.com"));
        snapshot = new DirectorySnapshot(
                List.of(new DirectorySnapshot.Dept("d1", "R&D", null)),
                List.of(new DirectorySnapshot.Person("u1", "Ann", "Ann@Acme.com", null, null, List.of("d1"), null,
                        true)));

        sync.sync();

        assertThat(pendingRows.list()).isEmpty(); // matched an account by its email
        assertThat(store.members).anyMatch(m -> m.userId().equals("local-2"));
    }

    @Test
    void matchesByPhoneAndLeavesHandKeptDataAlone() {
        User local = users.save(new User("local-1", "ann", "Ann", Set.of("ADMIN"), true, null, "+8613800000001",
                null, UserSource.LOCAL, Instant.now(), Instant.now(), false, "boss", null, null));
        users.save(new User("boss", "boss", "Boss", Set.of("MEMBER"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));
        store.rows.put("hand", Department.manual("hand", "Hand made", null, 0, null, Instant.now()));
        store.members.add(new DepartmentMember("local-1", "hand", true, null));
        snapshot = new DirectorySnapshot(
                List.of(new DirectorySnapshot.Dept("d1", "R&D", null)),
                List.of(new DirectorySnapshot.Person("u1", "Ann", null, "13800000001", null, List.of("d1"), "x9", true)));
        sync.sync();

        assertThat(users.listUsers()).hasSize(2);
        assertThat(users.findById("local-1").orElseThrow().managerUserId()).isEqualTo("boss");
        assertThat(pendingRows.list()).isEmpty(); // matched an account: nothing to activate
        assertThat(store.rows).containsKey("hand");
        assertThat(store.members).anyMatch(m -> m.departmentId().equals("hand"))
                .anyMatch(m -> m.departmentId().equals(store.rows.values().stream()
                        .filter(d -> d.provider().equals("feishu")).findFirst().orElseThrow().id()));
    }

    @Test
    void recordsWhatItCannotSettleAndMatchesBoundIdentities() {
        List<String> recorded = new ArrayList<>();
        sync.setConflicts(new com.superagent.platform.org.OrgSyncConflictService(null, null, null) {
            @Override public void record(String provider, String type, String externalId, String name, String detail) {
                recorded.add(type + ":" + externalId);
            }
            @Override public void clearOpen(String provider) {
                recorded.clear();
            }
        });
        sync.setIdentities(new com.superagent.core.user.UserIdentityStore() {
            @Override public List<com.superagent.core.user.UserIdentity> listByUser(String userId) {
                return List.of();
            }
            @Override public Optional<com.superagent.core.user.UserIdentity> find(String provider, String externalId) {
                return "u2".equals(externalId)
                        ? Optional.of(new com.superagent.core.user.UserIdentity("boss", "feishu", "u2", "Boss",
                                Instant.now(), Instant.now()))
                        : Optional.empty();
            }
            @Override public void save(com.superagent.core.user.UserIdentity identity) {
                throw new AssertionError("no binding expected during sync");
            }
            @Override public boolean delete(String userId, String provider) { return false; }
            @Override public void deleteByUser(String userId) { }
        });
        users.save(new User("local-1", "ann", "Ann", Set.of("USER"), true, null, "13800000009", null,
                UserSource.LOCAL, Instant.now(), Instant.now()));
        users.save(new User("boss", "boss", "Boss", Set.of("USER"), true, null, null, null,
                UserSource.LOCAL, Instant.now(), Instant.now()));
        snapshot = new DirectorySnapshot(
                List.of(new DirectorySnapshot.Dept("d1", "R&D", null)),
                List.of(new DirectorySnapshot.Person("u1", "Ann", null, "13800000001", null, List.of("d1"), "x9", true),
                        new DirectorySnapshot.Person("u2", "Boss", null, null, null, List.of("d1", "d9"), null, true),
                        new DirectorySnapshot.Person("u3", "Carl", null, "13800000003", null, List.of("d1"), null, true)));

        sync.sync();

        assertThat(recorded).containsExactlyInAnyOrder("phone_mismatch:u1", "manager_missing:u1",
                "department_missing:u2");
        assertThat(pendingRows.list()).extracting(PendingMember::name).containsExactlyInAnyOrder("Ann", "Carl");
        assertThat(users.findById("boss").orElseThrow().managerUserId()).isNull();
        assertThat(store.members).anyMatch(m -> m.userId().equals("boss")); // matched by its bound identity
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
        @Override public Optional<User> findByEmail(String email) {
            return rows.values().stream().filter(u -> email.equals(u.email())).findFirst();
        }
        @Override public User save(User user) { rows.put(user.id(), user); return user; }
        @Override public void delete(String id) { rows.remove(id); }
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
}
