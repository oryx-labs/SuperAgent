package com.superagent.platform.apitoken;

import com.superagent.core.apitoken.ApiToken;
import com.superagent.core.apitoken.ApiTokenStore;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Open API tokens: only the hash is kept, the plaintext is shown once, and revocation / expiry / user state end them. */
class ApiTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final Map<String, ApiToken> rows = new LinkedHashMap<>();
    private final Map<String, User> users = new LinkedHashMap<>();
    private final AtomicReference<String> userLookupTenant = new AtomicReference<>();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ApiTokenService service = new ApiTokenService(new FakeTokens(), new FakeUsers(), clock);

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        users.put("u1", user("u1", true, null));
        users.put("u2", user("u2", true, null));
        users.put("off", user("off", false, null));
        users.put("left", user("left", true, NOW.minusSeconds(60)));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void issuesOnceStoresOnlyTheHashAndLists() {
        ApiTokenService.Issued issued = service.issue("  ci  ", "u1", NOW.plusSeconds(3600), "admin");

        assertThat(issued.plaintext()).startsWith("sa_at_");
        assertThat(issued.token().prefix()).isEqualTo(issued.plaintext().substring(0, 14));
        assertThat(issued.token().name()).isEqualTo("ci");
        assertThat(issued.token().companyId()).isEqualTo("acme");
        assertThat(issued.token().userId()).isEqualTo("u1");
        assertThat(issued.token().createdBy()).isEqualTo("admin");
        assertThat(issued.token().createdAt()).isEqualTo(NOW);
        assertThat(issued.token().expiresAt()).isEqualTo(NOW.plusSeconds(3600));

        ApiToken stored = rows.get(issued.token().id());
        assertThat(stored.tokenHash()).hasSize(64).doesNotContain(issued.plaintext());
        assertThat(stored.tokenHash()).isEqualTo(ApiTokenService.hash(issued.plaintext()));
        assertThat(service.status(stored)).isEqualTo("active");

        assertThat(service.list()).singleElement().isEqualTo(stored);
    }

    @Test
    void rejectsInvalidIssueRequests() {
        assertThatThrownBy(() -> service.issue(" ", "u1", null, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("x".repeat(129), "u1", null, "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("ci", " ", null, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("ci", "nobody", null, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("ci", "off", null, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("ci", "left", null, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("ci", "u1", NOW, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThat(rows).isEmpty();
    }

    @Test
    void listNeedsATenantAndShowsOnlyThatCompany() {
        ApiTokenService.Issued acme = service.issue("acme", "u1", null, "admin");
        TenantContext.run("beta", () -> {
            service.issue("beta", "u1", null, "admin");
            assertThat(service.list()).singleElement().satisfies(t -> assertThat(t.name()).isEqualTo("beta"));
        });
        assertThat(service.list()).singleElement().satisfies(t -> assertThat(t.id()).isEqualTo(acme.token().id()));

        TenantContext.clear();
        assertThatThrownBy(service::list).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void revokeEndsTheTokenIsIdempotentAndScopedToTheCompany() {
        ApiTokenService.Issued issued = service.issue("ci", "u1", null, "admin");
        ApiToken revoked = service.revoke(issued.token().id(), "admin");
        assertThat(revoked.revokedAt()).isEqualTo(NOW);
        assertThat(service.status(revoked)).isEqualTo("revoked");
        assertThat(service.authenticate(issued.plaintext())).isEmpty();

        ApiToken again = service.revoke(issued.token().id(), "other-admin");
        assertThat(again.revokedAt()).isEqualTo(NOW);
        assertThat(rows.get(issued.token().id())).isEqualTo(revoked);

        assertThatThrownBy(() -> service.revoke("missing", "admin")).isInstanceOf(NotFoundException.class);
        TenantContext.run("beta", () -> assertThatThrownBy(() -> service.revoke(issued.token().id(), "admin"))
                .isInstanceOf(NotFoundException.class));
    }

    @Test
    void authenticateResolvesTheBoundUserAndRecordsUse() {
        ApiTokenService.Issued issued = service.issue("ci", "u1", null, "admin");

        ApiTokenService.Authenticated auth = service.authenticate(issued.plaintext()).orElseThrow();
        assertThat(auth.user().id()).isEqualTo("u1");
        assertThat(auth.token().id()).isEqualTo(issued.token().id());
        assertThat(auth.token().lastUsedAt()).isEqualTo(NOW);
        assertThat(rows.get(issued.token().id()).lastUsedAt()).isEqualTo(NOW);
        assertThat(userLookupTenant.get()).isEqualTo("acme");
    }

    @Test
    void authenticateLooksUpTheUserInTheTokensCompany() {
        String[] betaSecret = new String[1];
        TenantContext.run("beta", () -> betaSecret[0] = service.issue("beta", "u1", null, "admin").plaintext());

        ApiTokenService.Authenticated auth = service.authenticate(betaSecret[0]).orElseThrow();
        assertThat(auth.token().companyId()).isEqualTo("beta");
        assertThat(userLookupTenant.get()).isEqualTo("beta");
        assertThat(TenantContext.require()).isEqualTo("acme"); // restored after the lookup
    }

    @Test
    void authenticateRejectsEverythingThatIsNotALiveTokenOfALiveUser() {
        assertThat(service.authenticate(null)).isEmpty();
        assertThat(service.authenticate("sa_other")).isEmpty();
        assertThat(service.authenticate("sa_at_unknown")).isEmpty();

        ApiTokenService.Issued revoked = service.issue("revoked", "u1", null, "admin");
        service.revoke(revoked.token().id(), "admin");
        assertThat(service.authenticate(revoked.plaintext())).isEmpty();

        ApiTokenService.Issued expired = service.issue("expired", "u1", NOW.plusSeconds(1), "admin");
        assertThat(service.status(expired.token())).isEqualTo("active");
        ApiTokenService later = new ApiTokenService(new FakeTokens(), new FakeUsers(),
                Clock.fixed(NOW.plusSeconds(1), ZoneOffset.UTC));
        assertThat(later.status(expired.token())).isEqualTo("expired");
        assertThat(later.authenticate(expired.plaintext())).isEmpty();

        ApiTokenService.Issued disabled = service.issue("disabled", "u1", null, "admin");
        users.put("u1", user("u1", false, null));
        assertThat(service.authenticate(disabled.plaintext())).isEmpty();

        users.put("u1", user("u1", true, NOW.minusSeconds(1)));
        assertThat(service.authenticate(disabled.plaintext())).isEmpty();
    }

    private static User user(String id, boolean enabled, Instant leftAt) {
        return new User(id, id, id, Set.of("USER"), enabled, null, null, null, null, NOW, NOW, false, null, leftAt, null);
    }

    private final class FakeTokens implements ApiTokenStore {
        @Override public Optional<ApiToken> findById(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<ApiToken> findByHash(String tokenHash) {
            return rows.values().stream().filter(t -> t.tokenHash().equals(tokenHash)).findFirst();
        }
        @Override public List<ApiToken> listByCompany(String companyId) {
            return rows.values().stream().filter(t -> t.companyId().equals(companyId))
                    .sorted(Comparator.comparing(ApiToken::createdAt).reversed()).toList();
        }
        @Override public void create(ApiToken token) { rows.put(token.id(), token); }
        @Override public void update(ApiToken token) { rows.put(token.id(), token); }
    }

    private final class FakeUsers implements UserStore {
        @Override public List<User> listUsers() { return new ArrayList<>(users.values()); }
        @Override public Optional<User> findById(String id) {
            userLookupTenant.set(TenantContext.require());
            return Optional.ofNullable(users.get(id));
        }
        @Override public Optional<User> findByUsername(String username) { return Optional.empty(); }
        @Override public Optional<User> findByPhone(String phone) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String externalId) { return Optional.empty(); }
        @Override public User save(User user) { users.put(user.id(), user); return user; }
        @Override public void delete(String id) { users.remove(id); }
    }
}
