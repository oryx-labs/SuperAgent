package com.superagent.platform.invitation;

import com.superagent.api.invitation.InvitationRequests;
import com.superagent.core.invitation.Invitation;
import com.superagent.core.invitation.InvitationStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Invitations: a one-time link, the account made on acceptance, and nothing left to use twice. */
class InvitationServiceTest {

    private final Map<String, Invitation> invitations = new LinkedHashMap<>();
    private final Map<String, User> users = new LinkedHashMap<>();
    private final InvitationService service =
            new InvitationService(new FakeInvitations(), new FakeUsers(), new BCryptPasswordEncoder());

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void acceptingCreatesTheAccountOnce() {
        InvitationService.Issued issued = service.issue("admin",
                new InvitationRequests.Create("bob", "Bob", null, null));

        assertThat(issued.token()).startsWith("sinv_");
        assertThat(invitations.values()).singleElement()
                .satisfies(i -> assertThat(i.tokenHash()).doesNotContain(issued.token()));

        service.accept(issued.token(), "Secret#1");
        assertThat(users.values()).singleElement().satisfies(u -> {
            assertThat(u.username()).isEqualTo("bob");
            assertThat(u.enabled()).isTrue();
            assertThat(u.passwordHash()).isNotBlank();
        });
        assertThat(service.open()).isEmpty();
        assertThatThrownBy(() -> service.accept(issued.token(), "Secret#1"))
                .isInstanceOf(IllegalArgumentException.class); // used once
    }

    @Test
    void anExpiredInvitationIsRefused() {
        InvitationService.Issued issued = service.issue("admin",
                new InvitationRequests.Create("cat", "Cat", null, null));
        Invitation invitation = invitations.values().iterator().next();
        invitations.put(invitation.id(), new Invitation(invitation.id(), invitation.tokenHash(),
                invitation.username(), invitation.displayName(), invitation.phone(), invitation.roles(),
                invitation.createdBy(), invitation.createdAt(), Instant.now().minusSeconds(60), null, null));

        assertThatThrownBy(() -> service.accept(issued.token(), "Secret#1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(users.values()).isEmpty();
    }

    @Test
    void aTakenUsernameIsNotInvited() {
        users.put("u1", new User("u1", "bob", "Bob", Set.of("USER"), true, "x", null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));
        assertThatThrownBy(() -> service.issue("admin", new InvitationRequests.Create("bob", null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private final class FakeInvitations implements InvitationStore {
        @Override public Invitation save(Invitation i) { invitations.put(i.id(), i); return i; }
        @Override public Optional<Invitation> find(String id) { return Optional.ofNullable(invitations.get(id)); }
        @Override public Optional<CompanyInvitation> findByHashGlobal(String hash) {
            return invitations.values().stream().filter(i -> i.tokenHash().equals(hash)).findFirst()
                    .map(i -> new CompanyInvitation("acme", i));
        }
        @Override public List<Invitation> listOpen(Instant now) {
            return invitations.values().stream().filter(i -> i.open(now)).toList();
        }
        @Override public void delete(String id) { invitations.remove(id); }
    }

    private final class FakeUsers implements UserStore {
        @Override public List<User> listUsers() { return List.copyOf(users.values()); }
        @Override public Optional<User> findById(String id) { return Optional.ofNullable(users.get(id)); }
        @Override public Optional<User> findByUsername(String username) {
            return users.values().stream().filter(u -> u.username().equals(username)).findFirst();
        }
        @Override public Optional<User> findByPhone(String phone) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String externalId) { return Optional.empty(); }
        @Override public boolean phoneInUse(String phone, String exceptUserId) { return false; }
        @Override public User save(User user) { users.put(user.id(), user); return user; }
        @Override public void delete(String id) { users.remove(id); }
    }
}
