package com.superagent.handover;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** A departure hands the person's work to their manager, or to the owner when they had none. */
class DirectoryDepartureHandoverTest {

    private final Map<String, User> users = new LinkedHashMap<>();
    private final Map<String, Company> companies = new LinkedHashMap<>();
    private final List<String> handedOver = new ArrayList<>();
    private DirectoryDepartureHandover listener;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        companies.put("acme", new Company("acme", "Acme", true, null, null, null, null, "owner",
                Instant.now(), Instant.now()));
        users.put("owner", user("owner", null, null));
        users.put("manager", user("manager", null, null));
        HandoverService handover = new HandoverService(null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null) {
            @Override public com.superagent.api.handover.HandoverResultDto execute(String fromUsername,
                                                                                  String toUsername, boolean disableFromUser, String byUserId) {
                handedOver.add(fromUsername + "->" + toUsername);
                return null;
            }
        };
        listener = new DirectoryDepartureHandover(handover, new FakeUsers(), new FakeCompanies());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void handsWorkToTheManager() {
        users.put("gone", user("gone", Instant.now(), "manager"));
        listener.transfer("gone");
        assertThat(handedOver).containsExactly("gone->manager");
    }

    @Test
    void fallsBackToTheOwnerWithoutAManager() {
        users.put("gone", user("gone", Instant.now(), null));
        listener.transfer("gone");
        assertThat(handedOver).containsExactly("gone->owner");
    }

    @Test
    void nothingForAnAccountThatDidNotLeaveOrAManagerThatIsGone() {
        users.put("here", user("here", null, "manager"));
        users.put("gone", user("gone", Instant.now(), "disabled"));
        users.put("disabled", user("disabled", Instant.now(), "manager"));
        users.put("disabled", new User("disabled", "disabled", "Disabled", Set.of("USER"), false, null, null, null,
                UserSource.LOCAL, Instant.now(), Instant.now(), false, "manager", Instant.now(), null));

        listener.transfer("here");
        listener.transfer("gone");
        listener.transfer("unknown");

        assertThat(handedOver).isEmpty();
    }

    private User user(String id, Instant leftAt, String manager) {
        return new User(id, id, id, Set.of("USER"), true, null, null, null, UserSource.LOCAL, Instant.now(),
                Instant.now(), false, manager, leftAt, null);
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

    private final class FakeCompanies implements CompanyStore {
        @Override public List<Company> list() { return List.copyOf(companies.values()); }
        @Override public Optional<Company> find(String id) { return Optional.ofNullable(companies.get(id)); }
        @Override public Company save(Company c) { companies.put(c.id(), c); return c; }
    }
}
