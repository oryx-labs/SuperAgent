package com.superagent.platform.sso;

import com.superagent.core.auth.OAuthStateStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.user.IdentityNotLinkedException;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentity;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SSO: only configured providers are offered, the state is single use, and only a bound identity may sign in. */
class SsoServiceTest {

    private final FakeClient client = new FakeClient();
    private final List<UserIdentity> bindings = new ArrayList<>();
    private final Map<String, User> users = new LinkedHashMap<>();
    private final Map<String, Company> companies = new LinkedHashMap<>();
    private final SsoService service =
            new SsoService(List.of(client), new FakeIdentities(), new FakeUsers(), new FakeCompanies());

    SsoServiceTest() {
        companies.put("acme", new Company("acme", "Acme", true, null, null, null, null, "owner",
                Instant.now(), Instant.now()));
        users.put("u1", new User("u1", "ada", "Ada", Set.of("USER"), true, null, null, null, UserSource.LOCAL,
                Instant.now(), Instant.now()));
    }

    @Test
    void onlyConfiguredProvidersAreOffered() {
        assertThat(service.providers("acme")).singleElement()
                .satisfies(p -> assertThat(p.provider()).isEqualTo("oidc"));
        client.ready = false;
        assertThat(service.providers("acme")).isEmpty();
    }

    @Test
    void aBoundIdentitySignsInOnceAndTheStateCannotBeReplayed() {
        String url = service.start("acme", "oidc", "https://ai.acme.com/api/v1/auth/sso/oidc/callback");
        String state = param(url, "state");

        bindings.add(new UserIdentity("u1", "oidc", "sub-1", "Ada", Instant.now(), Instant.now()));
        SsoService.SignedIn signed = service.callback("oidc", state, "code-1");
        assertThat(signed.companyId()).isEqualTo("acme");
        assertThat(signed.user().id()).isEqualTo("u1");

        assertThatThrownBy(() -> service.callback("oidc", state, "code-1"))
                .isInstanceOf(IllegalArgumentException.class); // the state was already spent
    }

    @Test
    void groupsTheProviderVouchesForAreReportedAndNothingWhenItSaysNone() {
        List<Object> published = new ArrayList<>();
        service.setEvents(published::add);
        bindings.add(new UserIdentity("u1", "oidc", "sub-1", "Ada", Instant.now(), Instant.now()));

        service.callback("oidc", param(service.start("acme", "oidc", "https://ai.acme.com/cb"), "state"), "c1");
        assertThat(published).isEmpty();

        client.groups = List.of("sales", "eng");
        service.callback("oidc", param(service.start("acme", "oidc", "https://ai.acme.com/cb"), "state"), "c2");
        assertThat(published).singleElement().isEqualTo(
                new com.superagent.core.user.SsoGroupsReported("acme", "u1", "oidc", List.of("sales", "eng")));
    }

    @Test
    void anIdentityNobodyBoundIsRefused() {
        String url = service.start("acme", "oidc", "https://ai.acme.com/cb");
        String state = param(url, "state");

        assertThatThrownBy(() -> service.callback("oidc", state, "code-1"))
                .isInstanceOf(IdentityNotLinkedException.class);
    }

    @Test
    void theHandshakeProvesItselfWithPkceAndTheVerifierNeverLeavesTheServer() {
        String url = service.start("acme", "oidc", "https://ai.acme.com/cb");
        String state = param(url, "state");
        String challenge = param(url, "code_challenge");

        assertThat(url).contains("&code_challenge_method=S256");
        assertThat(challenge).isNotBlank().hasSize(43);

        bindings.add(new UserIdentity("u1", "oidc", "sub-1", "Ada", Instant.now(), Instant.now()));
        service.callback("oidc", state, "code-1");
        assertThat(client.verifier).isNotBlank().hasSize(43).isNotEqualTo(challenge);
        assertThat(SsoService.challenge(client.verifier)).isEqualTo(challenge);
        assertThat(url).doesNotContain(client.verifier);
    }

    @Test
    void anUnknownStateIsRefused() {
        assertThatThrownBy(() -> service.callback("oidc", "not-a-state", "code"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.callback("saml", null, "code"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** The handshake is saved in the shared state store, so the callback can land on another router. */
    @Test
    void aHandshakeStartedOnOneRouterIsFinishedOnAnother() {
        SharedStates states = new SharedStates();
        SsoService first = new SsoService(List.of(client), new FakeIdentities(), new FakeUsers(), new FakeCompanies());
        SsoService second = new SsoService(List.of(client), new FakeIdentities(), new FakeUsers(), new FakeCompanies());
        first.setStates(states);
        second.setStates(states);

        String url = first.start("acme", "oidc", "https://ai.acme.com/api/v1/auth/sso/oidc/callback");
        String state = param(url, "state");
        assertThat(states.saved).containsKey(state);
        assertThat(states.saved.get(state).kind()).isEqualTo(SsoService.STATE_KIND);
        assertThat(states.saved.get(state).companyId()).isEqualTo("acme");

        bindings.add(new UserIdentity("u1", "oidc", "sub-1", "Ada", Instant.now(), Instant.now()));
        SsoService.SignedIn signed = second.callback("oidc", state, "code-1");
        assertThat(signed.companyId()).isEqualTo("acme");
        assertThat(signed.user().id()).isEqualTo("u1");
        assertThat(states.saved).isEmpty(); // single use
    }

    private static final class SharedStates implements OAuthStateStore {
        final Map<String, State> saved = new ConcurrentHashMap<>();

        @Override public void save(State s) { saved.put(s.state(), s); }

        @Override
        public Optional<State> take(String kind, String state, Instant now) {
            State s = saved.get(state);
            if (s == null || !s.kind().equals(kind) || !s.expiresAt().isAfter(now)) {
                return Optional.empty();
            }
            saved.remove(state);
            return Optional.of(s);
        }

        @Override public void prune(Instant now) { saved.values().removeIf(s -> !s.expiresAt().isAfter(now)); }
    }

    private static String param(String url, String name) {
        for (String part : url.substring(url.indexOf('?') + 1).split("&")) {
            if (part.startsWith(name + "=")) {
                return part.substring(name.length() + 1);
            }
        }
        return null;
    }

    private static final class FakeClient implements SsoClient {
        boolean ready = true;
        String verifier;
        @Override public String provider() { return "oidc"; }
        @Override public String label() { return "SSO"; }
        @Override public boolean ready() { return ready; }
        @Override public String authorizeUrl(String redirectUri, String state) {
            return "https://idp.example/authorize?client_id=x&state=" + state;
        }
        @Override public String authorizeUrl(String redirectUri, String state, String codeChallenge) {
            return authorizeUrl(redirectUri, state) + "&code_challenge=" + codeChallenge
                    + "&code_challenge_method=S256";
        }
        List<String> groups; // null: the provider says nothing about groups
        @Override public SsoIdentity exchange(String code, String redirectUri) {
            return new SsoIdentity("oidc", "sub-1", "Ada", groups);
        }
        @Override public SsoIdentity exchange(String code, String redirectUri, String codeVerifier) {
            verifier = codeVerifier;
            return exchange(code, redirectUri);
        }
    }

    private final class FakeIdentities implements UserIdentityStore {
        @Override public List<UserIdentity> listByUser(String userId) {
            return bindings.stream().filter(i -> i.userId().equals(userId)).toList();
        }
        @Override public Optional<UserIdentity> find(String provider, String externalId) {
            return bindings.stream()
                    .filter(i -> i.provider().equals(provider) && i.externalId().equals(externalId)).findFirst();
        }
        @Override public void save(UserIdentity identity) { bindings.add(identity); }
        @Override public boolean delete(String userId, String provider) {
            return bindings.removeIf(i -> i.userId().equals(userId) && i.provider().equals(provider));
        }
        @Override public void deleteByUser(String userId) { bindings.removeIf(i -> i.userId().equals(userId)); }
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
