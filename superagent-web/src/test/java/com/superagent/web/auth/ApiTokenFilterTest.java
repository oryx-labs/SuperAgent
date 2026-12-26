package com.superagent.web.auth;

import com.superagent.core.apitoken.ApiToken;
import com.superagent.core.apitoken.ApiTokenStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.platform.apitoken.ApiTokenService;
import com.superagent.platform.tenant.CompanyService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** An API token stands in for the session cookie: the request runs as the bound user and company, then nothing is left behind. */
class ApiTokenFilterTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final Map<String, ApiToken> rows = new LinkedHashMap<>();
    private final Map<String, User> users = new LinkedHashMap<>();
    private final ApiTokenService service = new ApiTokenService(new FakeTokens(), new FakeUsers(),
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final CompanyStore companyStore = mock(CompanyStore.class);
    private final CompanyService companies = new CompanyService(companyStore, e -> { });
    private final ApiTokenFilter filter = new ApiTokenFilter(service);

    ApiTokenFilterTest() {
        when(companyStore.find("acme")).thenReturn(Optional.of(
                new Company("acme", "Acme", true, null, NOW, NOW)));
        users.put("u1", user("u1", Set.of("USER")));
        users.put("admin", user("admin", Set.of("ADMIN")));
        users.put("owner", user("owner", Set.of("USER")));
    }

    @BeforeEach
    void enterCompany() {
        TenantContext.set("acme");
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void extractsTheTokenFromTheAuthorizationHeaderTheApiHeaderOrTheQuery() {
        assertThat(tokenOf(req -> req.addHeader("Authorization", "Bearer sa_at_abc"))).isEqualTo("sa_at_abc");
        assertThat(tokenOf(req -> req.addHeader("Authorization", "bearer  sa_at_abc "))).isEqualTo("sa_at_abc");
        assertThat(tokenOf(req -> req.addHeader("Authorization", "Bearer worker-token"))).isNull();
        assertThat(tokenOf(req -> req.addHeader("Authorization", "Basic abc"))).isNull();
        assertThat(tokenOf(req -> req.addHeader("X-Api-Token", "anything"))).isEqualTo("anything");
        assertThat(tokenOf(req -> req.addHeader("X-Api-Token", " "))).isNull();
        assertThat(tokenOf(req -> req.setParameter("token", "sa_at_query"))).isEqualTo("sa_at_query");
        assertThat(tokenOf(req -> req.setParameter("token", "not-a-token"))).isNull();
        assertThat(tokenOf(req -> { })).isNull();
    }

    @Test
    void onlyLooksAtApiPaths() {
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/index.html"))).isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/login"))).isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/api/v1/tasks"))).isFalse();
    }

    @Test
    void aValidTokenRunsTheRequestAsItsUserAndRestoresTheContext() throws Exception {
        ApiTokenService.Issued issued = service.issue("ci", "u1", null, "admin");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/tasks");
        request.addHeader("Authorization", "Bearer " + issued.plaintext());
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Authentication> seen = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seen.set(SecurityContextHolder.getContext().getAuthentication()));

        Authentication auth = seen.get();
        assertThat(auth).isNotNull();
        assertThat(auth.isAuthenticated()).isTrue();
        assertThat(auth.getPrincipal()).isInstanceOf(TenantUser.class);
        TenantUser principal = (TenantUser) auth.getPrincipal();
        assertThat(principal.getUsername()).isEqualTo("u1");
        assertThat(principal.companyId()).isEqualTo("acme");
        assertThat(principal.loginName()).isEqualTo("u1");
        assertThat(auth.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_USER");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(rows.get(issued.token().id()).lastUsedAt()).isEqualTo(NOW);
    }

    @Test
    void theTokenCarriesTheUsersRoles() throws Exception {
        ApiTokenService.Issued admin = service.issue("admin", "admin", null, "admin");
        AtomicReference<Authentication> seen = new AtomicReference<>();
        filter.doFilter(request("/api/v1/admin/api-tokens", admin.plaintext()), new MockHttpServletResponse(),
                (req, res) -> seen.set(SecurityContextHolder.getContext().getAuthentication()));
        assertThat(seen.get().getAuthorities()).extracting(Object::toString).contains("ROLE_ADMIN");
    }

    @Test
    void aQueryTokenWorksForFileDownloadsAndSseToo() throws Exception {
        ApiTokenService.Issued issued = service.issue("ci", "u1", null, "admin");
        for (String path : List.of("/api/v1/files/f1/content", "/api/v1/events/stream")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.setParameter("token", issued.plaintext());
            AtomicReference<String> seen = new AtomicReference<>();
            filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                    seen.set(((TenantUser) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).getUsername()));
            assertThat(seen.get()).isEqualTo("u1");
        }
    }

    @Test
    void anInvalidTokenAnswers401AndNeverCallsTheChain() throws Exception {
        MockHttpServletRequest request = request("/api/v1/tasks", "sa_at_does_not_exist");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicInteger called = new AtomicInteger();

        filter.doFilter(request, response, (req, res) -> called.incrementAndGet());

        assertThat(called.get()).isZero();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString()).contains("unauthorized");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void noTokenOrANonApiBearerLeavesTheRequestAlone() throws Exception {
        AtomicInteger called = new AtomicInteger();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/tasks"), new MockHttpServletResponse(),
                (req, res) -> {
                    called.incrementAndGet();
                    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
                });
        MockHttpServletRequest bearer = new MockHttpServletRequest("GET", "/api/v1/worker/connect");
        bearer.addHeader("Authorization", "Bearer a-worker-token");
        filter.doFilter(bearer, new MockHttpServletResponse(), (req, res) -> {
            called.incrementAndGet();
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        });
        assertThat(called.get()).isEqualTo(2);
    }

    @Test
    void keepsTheTokenContextForTheSecurityHandlersWhenTheChainThrows() {
        ApiTokenService.Issued issued = service.issue("ci", "u1", null, "admin");
        FilterChain failing = (req, res) -> {
            throw new ServletException("boom");
        };
        assertThatThrownBy(() -> filter.doFilter(request("/api/v1/tasks", issued.plaintext()),
                new MockHttpServletResponse(), failing)).isInstanceOf(ServletException.class);
        // The denial handlers outside the filter see the token's user, so a forbidden call is 403, not 401.
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isInstanceOf(TenantUser.class);
    }

    private static MockHttpServletRequest request(String path, String token) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }

    private static String tokenOf(java.util.function.Consumer<MockHttpServletRequest> setup) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/tasks");
        setup.accept(request);
        return ApiTokenFilter.tokenOf(request);
    }

    private static User user(String id, Set<String> roles) {
        return new User(id, id, id, roles, true, null, null, null, null, NOW, NOW, false, null, null, null);
    }

    private final class FakeTokens implements ApiTokenStore {
        @Override public Optional<ApiToken> findById(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<ApiToken> findByHash(String tokenHash) {
            return rows.values().stream().filter(t -> t.tokenHash().equals(tokenHash)).findFirst();
        }
        @Override public List<ApiToken> listByCompany(String companyId) {
            return new ArrayList<>(rows.values());
        }
        @Override public void create(ApiToken token) { rows.put(token.id(), token); }
        @Override public void update(ApiToken token) { rows.put(token.id(), token); }
    }

    private final class FakeUsers implements UserStore {
        @Override public List<User> listUsers() { return new ArrayList<>(users.values()); }
        @Override public Optional<User> findById(String id) { return Optional.ofNullable(users.get(id)); }
        @Override public Optional<User> findByUsername(String username) { return Optional.empty(); }
        @Override public Optional<User> findByPhone(String phone) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String externalId) { return Optional.empty(); }
        @Override public User save(User user) { users.put(user.id(), user); return user; }
        @Override public void delete(String id) { users.remove(id); }
    }
}
