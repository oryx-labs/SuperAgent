package com.superagent.platform.user;

import com.superagent.api.user.SaveUserRequest;
import com.superagent.api.user.UserDto;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.platform.tenant.QuotaService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** User provisioning leaves an audit trail: who was added, given a role, disabled, reset or removed. */
class AuditTrailTest {

    private final Map<String, User> users = new LinkedHashMap<>();
    private final List<String> actions = new ArrayList<>();
    private final List<Object> published = new ArrayList<>();
    private final AuditRecorder recorder =
            (actor, action, targetType, targetId, targetName, detail) -> actions.add(action);
    private final UserService service = new UserService(new FakeUsers(), new BCryptPasswordEncoder(4),
            new QuotaService(new NoCompanies(), null, 0, 0, 0),
            org.mockito.Mockito.mock(UserIdentityStore.class));

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        users.put("admin", new User("admin", "admin", "Admin", Set.of("ADMIN"), true, null, null, null,
                UserSource.LOCAL, Instant.now(), Instant.now()));
        service.setAudit(recorder);
        service.setEvents(published::add);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void recordsUserLifecycleChanges() {
        UserDto bob = service.create(new SaveUserRequest("bob", "Bob", List.of("USER"), true, "Secret#1",
                "13800001234", null, null, "local"), "admin");
        service.update(bob.id(), new SaveUserRequest(null, null, List.of("ADMIN"), null, null, null, null, null, null),
                "admin");
        service.update(bob.id(), new SaveUserRequest(null, null, null, false, null, null, null, null, null), "admin");
        service.update(bob.id(), new SaveUserRequest(null, null, null, null, "Changed#1", null, null, null, null), "admin");
        service.delete(bob.id(), "admin");

        assertThat(actions).containsExactly("user.create", "user.roles", "user.disable", "user.password.reset",
                "user.delete");
        assertThat(published).filteredOn(com.superagent.core.user.RolesChanged.class::isInstance)
                .as("only the change of roles ends their sessions for it")
                .containsExactly(new com.superagent.core.user.RolesChanged("acme", bob.id()));
    }

    private final class FakeUsers implements UserStore {
        @Override public List<User> listUsers() { return List.copyOf(users.values()); }
        @Override public Optional<User> findById(String id) { return Optional.ofNullable(users.get(id)); }
        @Override public Optional<User> findByUsername(String username) {
            return users.values().stream().filter(u -> u.username().equals(username)).findFirst();
        }
        @Override public Optional<User> findByPhone(String phone) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String externalId) { return Optional.empty(); }
        @Override public User save(User user) { users.put(user.id(), user); return user; }
        @Override public void delete(String id) { users.remove(id); }
    }

    /** No company row: quotas fall back to their defaults (0 = unlimited). */
    private static final class NoCompanies implements CompanyStore {
        @Override public List<Company> list() { return List.of(); }
        @Override public Optional<Company> find(String id) { return Optional.empty(); }
        @Override public Company save(Company c) { return c; }
    }
}
