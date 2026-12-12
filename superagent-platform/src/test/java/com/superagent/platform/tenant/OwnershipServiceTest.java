package com.superagent.platform.tenant;

import com.superagent.core.error.ConflictException;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Ownership transfers: only the current owner starts one, the target must be an enabled member, both stay admins. */
class OwnershipServiceTest {

    private final Map<String, Company> companies = new LinkedHashMap<>();
    private final Map<String, User> users = new LinkedHashMap<>();
    private final OwnershipService service = new OwnershipService(new FakeCompanies(), new FakeUsers());

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        companies.put("acme", new Company("acme", "Acme", true, null, null, null, null, "owner",
                Instant.now(), Instant.now()));
        users.put("owner", user("owner", Set.of("ADMIN"), true));
        users.put("admin", user("admin", Set.of("ADMIN"), true));
        users.put("member", user("member", Set.of("USER"), true));
        users.put("gone", user("gone", Set.of("USER"), false));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void onlyTheOwnerTransfersAndBothStayAdministrators() {
        assertThatThrownBy(() -> service.transfer("admin", "member"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.transfer("owner", "gone"))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.transfer("owner", "owner"))
                .isInstanceOf(ConflictException.class);

        service.transfer("owner", "member");

        assertThat(companies.get("acme").ownerUserId()).isEqualTo("member");
        assertThat(users.get("member").roles()).contains("ADMIN");
        assertThat(users.get("owner").roles()).contains("ADMIN"); // the previous owner stays an administrator
    }

    private static User user(String id, Set<String> roles, boolean enabled) {
        return new User(id, id, id, roles, enabled, null, null, null, UserSource.LOCAL, Instant.now(), Instant.now());
    }

    private final class FakeCompanies implements CompanyStore {
        @Override public List<Company> list() { return List.copyOf(companies.values()); }
        @Override public Optional<Company> find(String id) { return Optional.ofNullable(companies.get(id)); }
        @Override public Company save(Company c) { companies.put(c.id(), c); return c; }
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
}
