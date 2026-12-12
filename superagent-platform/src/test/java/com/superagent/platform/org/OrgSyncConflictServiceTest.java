package com.superagent.platform.org;

import com.superagent.api.org.OrgSyncConflictDto;
import com.superagent.core.error.ConflictException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.org.OrgSyncConflict;
import com.superagent.core.org.OrgSyncConflictStore;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Directory conflicts: recorded once per person and kind, dismissed or bound to an account. */
class OrgSyncConflictServiceTest {

    private final Map<String, OrgSyncConflict> conflicts = new LinkedHashMap<>();
    private final Map<String, User> users = new LinkedHashMap<>();
    private final List<UserIdentity> identities = new ArrayList<>();
    private final OrgSyncConflictService service =
            new OrgSyncConflictService(new FakeConflicts(), new FakeUsers(), new FakeIdentities());

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        users.put("alice", new User("alice", "alice", "Alice", Set.of("USER"), true, "13800000000", null, null,
                UserSource.LOCAL, Instant.now(), Instant.now()));
        users.put("bob", new User("bob", "bob", "Bob", Set.of("USER"), true, "13900000000", null, null,
                UserSource.LOCAL, Instant.now(), Instant.now()));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void aConflictIsRecordedOnceAndClearedOnlyWhenOpen() {
        service.record("feishu", OrgSyncConflictService.SAME_NAME, "ou_1", "Alice", "已有同名账号");
        service.record("feishu", OrgSyncConflictService.SAME_NAME, "ou_1", "Alice", "已有同名账号");
        service.record("feishu", OrgSyncConflictService.PHONE_MISMATCH, "ou_2", "Bob", "手机号不一致");

        assertThat(service.open()).hasSize(2);

        String id = service.open().getFirst().id();
        service.resolve(id, "dismiss", null, "admin");
        assertThat(service.open()).hasSize(1);

        service.clearOpen("feishu");
        assertThat(service.open()).isEmpty();
        assertThat(conflicts.values()).anyMatch(c -> OrgSyncConflict.RESOLVED.equals(c.status())); // history stays
    }

    @Test
    void bindingLinksTheDirectoryAccountAndLaterSyncsMatchIt() {
        service.record("feishu", OrgSyncConflictService.SAME_NAME, "ou_1", "Alice Xu", "已有同名账号");
        OrgSyncConflictDto conflict = service.open().getFirst();

        assertThatThrownBy(() -> service.resolve(conflict.id(), "bind", "nobody", "admin"))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.resolve(conflict.id(), "bind", null, "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.resolve(conflict.id(), "rename", "alice", "admin"))
                .isInstanceOf(IllegalArgumentException.class);

        OrgSyncConflictDto resolved = service.resolve(conflict.id(), "bind", "alice", "admin");

        assertThat(resolved.status()).isEqualTo(OrgSyncConflict.RESOLVED);
        assertThat(identities).singleElement()
                .satisfies(i -> assertThat(i.provider()).isEqualTo("feishu"))
                .satisfies(i -> assertThat(i.externalId()).isEqualTo("ou_1"))
                .satisfies(i -> assertThat(i.userId()).isEqualTo("alice"));
        // the same directory account cannot be bound to a second employee
        service.record("feishu", OrgSyncConflictService.SAME_NAME, "ou_1", "Alice Xu", "已有同名账号");
        assertThatThrownBy(() -> service.resolve(service.open().getFirst().id(), "bind", "bob", "admin"))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.resolve(resolved.id(), "dismiss", null, "admin"))
                .isInstanceOf(ConflictException.class);
    }

    private final class FakeConflicts implements OrgSyncConflictStore {
        @Override public List<OrgSyncConflict> list() { return List.copyOf(conflicts.values()); }
        @Override public Optional<OrgSyncConflict> find(String id) { return Optional.ofNullable(conflicts.get(id)); }
        @Override public Optional<OrgSyncConflict> findOpen(String provider, String type, String externalId) {
            return conflicts.values().stream().filter(c -> OrgSyncConflict.OPEN.equals(c.status()))
                    .filter(c -> c.provider().equals(provider) && c.type().equals(type)
                            && c.externalId().equals(externalId)).findFirst();
        }
        @Override public OrgSyncConflict save(OrgSyncConflict conflict) { conflicts.put(conflict.id(), conflict); return conflict; }
        @Override public void delete(String id) { conflicts.remove(id); }
        @Override public void deleteOpen(String provider) {
            conflicts.values().removeIf(c -> c.provider().equals(provider)
                    && OrgSyncConflict.OPEN.equals(c.status()));
        }
    }

    private final class FakeUsers implements UserStore {
        @Override public List<User> listUsers() { return List.copyOf(users.values()); }
        @Override public Optional<User> findById(String id) { return Optional.ofNullable(users.get(id)); }
        @Override public Optional<User> findByUsername(String username) { return Optional.empty(); }
        @Override public Optional<User> findByPhone(String phone) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String externalId) { return Optional.empty(); }
        @Override public User save(User user) { users.put(user.id(), user); return user; }
        @Override public void delete(String id) { users.remove(id); }
    }

    private final class FakeIdentities implements UserIdentityStore {
        @Override public List<UserIdentity> listByUser(String userId) {
            return identities.stream().filter(i -> i.userId().equals(userId)).toList();
        }
        @Override public Optional<UserIdentity> find(String provider, String externalId) {
            return identities.stream()
                    .filter(i -> i.provider().equals(provider) && i.externalId().equals(externalId)).findFirst();
        }
        @Override public void save(UserIdentity identity) {
            if (find(identity.provider(), identity.externalId()).isPresent()) {
                throw new ConflictException("already bound");
            }
            identities.add(identity);
        }
        @Override public boolean delete(String userId, String provider) {
            return identities.removeIf(i -> i.userId().equals(userId) && i.provider().equals(provider));
        }
        @Override public void deleteByUser(String userId) {
            identities.removeIf(i -> i.userId().equals(userId));
        }
    }
}
