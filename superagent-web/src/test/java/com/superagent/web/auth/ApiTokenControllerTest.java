package com.superagent.web.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.api.ApiPaths;
import com.superagent.core.apitoken.ApiToken;
import com.superagent.core.apitoken.ApiTokenStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.platform.apitoken.ApiTokenService;
import com.superagent.platform.mfa.MfaService;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.settings.LoginSettingsService;
import com.superagent.platform.tenant.CompanyService;
import com.superagent.platform.user.AccountService;
import com.superagent.web.GlobalExceptionHandler;
import com.superagent.web.apitoken.ApiTokenController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.web.ServletTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole filter chain (real {@link SecurityConfig}) with a session cookie or an API token: both resolve the same
 * user and company, tokens inherit the bound user's rights, and a brand-new endpoint is covered without extra code.
 */
@ResourceLock("spring-boot-logging")
@SpringBootTest(classes = ApiTokenControllerTest.TestApp.class)
@AutoConfigureMockMvc
@Execution(ExecutionMode.SAME_THREAD)
@TestExecutionListeners(listeners = {
        ServletTestExecutionListener.class,
        DependencyInjectionTestExecutionListener.class
})
class ApiTokenControllerTest {

    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = DataSourceAutoConfiguration.class)
    @Import({
            SecurityConfig.class,
            GlobalExceptionHandler.class,
            ApiTokenController.class,
            ApiTokenControllerTest.ProbeController.class
    })
    static class TestApp {

        @Bean
        MutableClock mutableClock() {
            return new MutableClock(BASE);
        }

        @Bean
        LoginAttempts loginAttempts() {
            return new LoginAttempts();
        }

        @Bean
        SessionDirectory sessionDirectory() {
            return new SessionDirectory();
        }

        @Bean
        MfaChallenges mfaChallenges() {
            return new MfaChallenges();
        }

        @Bean
        MfaService mfaService() {
            return mock(MfaService.class);
        }

        @Bean
        LoginSettingsService loginSettingsService() {
            return mock(LoginSettingsService.class);
        }

        @Bean
        AccountService accountService() {
            return mock(AccountService.class);
        }

        @Bean
        AuditService auditService() {
            return mock(AuditService.class);
        }

        @Bean
        FakeCompanies companyStore() {
            return new FakeCompanies();
        }

        @Bean
        CompanyService companyService(FakeCompanies companies, ApplicationEventPublisher events) {
            return new CompanyService(companies, events);
        }

        @Bean
        FakeUsers userStore() {
            return new FakeUsers();
        }

        @Bean
        FakeTokens apiTokenStore() {
            return new FakeTokens();
        }

        @Bean
        ApiTokenService apiTokenService(FakeTokens tokens, FakeUsers users, MutableClock clock) {
            return new ApiTokenService(tokens, users, clock);
        }
    }

    /** A few endpoints standing in for the real ones: who the request resolved to, and the special transport cases. */
    @RestController
    static class ProbeController {

        @GetMapping("/api/v1/probe")
        Map<String, Object> probe(Authentication auth) {
            return who(auth);
        }

        @GetMapping("/api/v1/probe-new")
        Map<String, Object> probeNew(Authentication auth) {
            return who(auth);
        }

        @GetMapping("/api/v1/files/{id}/content")
        ResponseEntity<String> fileContent(@PathVariable String id, Authentication auth) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body("file:" + id + ":" + auth.getName());
        }

        @GetMapping(value = "/api/v1/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        ResponseEntity<String> stream(Authentication auth) {
            return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                    .body("data: " + auth.getName() + "\n\n");
        }

        @GetMapping({ApiPaths.WORKER_CONNECT, ApiPaths.WORKER_CONNECT_LEGACY})
        Map<String, Object> workerConnect(Authentication auth) {
            Map<String, Object> body = new LinkedHashMap<>();
            boolean resolved = auth != null && auth.getPrincipal() instanceof TenantUser;
            body.put("user", resolved ? auth.getName() : null);
            body.put("company", TenantContext.current().orElse(null));
            return body;
        }

        private static Map<String, Object> who(Authentication auth) {
            TenantUser u = (TenantUser) auth.getPrincipal();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", auth.getName());
            body.put("loginName", u.loginName());
            body.put("company", TenantContext.require());
            body.put("roles", auth.getAuthorities().stream().map(Object::toString).sorted().toList());
            return body;
        }
    }

    static final class FakeCompanies implements CompanyStore {
        private final Map<String, Company> map = new ConcurrentHashMap<>();

        @Override public List<Company> list() { return List.copyOf(map.values()); }
        @Override public Optional<Company> find(String id) { return Optional.ofNullable(map.get(id)); }
        @Override public Company save(Company company) { map.put(company.id(), company); return company; }
        void reset() {
            map.clear();
            map.put("acme", new Company("acme", "Acme", true, null, BASE, BASE));
        }
    }

    static final class FakeUsers implements UserStore {
        private final Map<String, Map<String, User>> byCompany = new ConcurrentHashMap<>();

        private Map<String, User> current() {
            return byCompany.computeIfAbsent(TenantContext.require(), k -> new ConcurrentHashMap<>());
        }

        @Override public List<User> listUsers() { return List.copyOf(current().values()); }
        @Override public Optional<User> findById(String id) { return Optional.ofNullable(current().get(id)); }
        @Override public Optional<User> findByUsername(String username) {
            return current().values().stream().filter(u -> u.username().equals(username)).findFirst();
        }
        @Override public Optional<User> findByPhone(String phone) { return Optional.empty(); }
        @Override public Optional<User> findByExternalId(String externalId) { return Optional.empty(); }
        @Override public User save(User user) { current().put(user.id(), user); return user; }
        @Override public void delete(String id) { current().remove(id); }

        void reset() {
            byCompany.clear();
            TenantContext.run("acme", () -> {
                save(user("u-admin", "admin", "Alice Admin", Set.of("ADMIN", "USER"), true, null));
                save(user("u-user", "bob", "Bob Member", Set.of("USER"), true, null));
                save(user("u-disabled", "carol", "Carol Off", Set.of("USER"), false, null));
                save(user("u-left", "dave", "Dave Gone", Set.of("USER"), true, BASE.minusSeconds(60)));
            });
        }

        User inAcme(String id) {
            return TenantContext.call("acme", () -> findById(id).orElseThrow());
        }

        static User user(String id, String username, String displayName, Set<String> roles, boolean enabled,
                         Instant leftAt) {
            return new User(id, username, displayName, roles, enabled, null, null, null, null, BASE, BASE, false,
                    null, leftAt, null);
        }
    }

    static final class FakeTokens implements ApiTokenStore {
        private final Map<String, ApiToken> rows = new LinkedHashMap<>();

        @Override public synchronized Optional<ApiToken> findById(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public synchronized Optional<ApiToken> findByHash(String tokenHash) {
            return rows.values().stream().filter(t -> t.tokenHash().equals(tokenHash)).findFirst();
        }
        @Override public synchronized List<ApiToken> listByCompany(String companyId) {
            return rows.values().stream().filter(t -> t.companyId().equals(companyId))
                    .sorted(Comparator.comparing(ApiToken::createdAt).reversed()).toList();
        }
        @Override public synchronized void create(ApiToken token) { rows.put(token.id(), token); }
        @Override public synchronized void update(ApiToken token) { rows.put(token.id(), token); }
        synchronized void reset() { rows.clear(); }
        synchronized List<ApiToken> all() { return new ArrayList<>(rows.values()); }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        MutableClock(Instant start) {
            now = new AtomicReference<>(start);
        }

        void reset() { now.set(BASE); }
        void advance(Duration d) { now.updateAndGet(t -> t.plus(d)); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }

    @Autowired private MockMvc mvc;
    @Autowired private FakeCompanies companyStore;
    @Autowired private FakeUsers users;
    @Autowired private FakeTokens tokenStore;
    @Autowired private MutableClock clock;
    @Autowired private CompanyService companies;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        companyStore.reset();
        users.reset();
        tokenStore.reset();
        clock.reset();
    }

    @Test
    void adminSeesTheListCreatesATokenWhoseSecretIsShownOnceAndRevokesIt() throws Exception {
        // Empty state first.
        JsonNode empty = body(mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).session(session("u-admin")))
                .andExpect(status().isOk()).andReturn());
        assertThat(empty.path("data").isArray()).isTrue();
        assertThat(empty.path("data")).isEmpty();

        MvcResult created = mvc.perform(post(ApiPaths.ADMIN_API_TOKENS).session(session("u-admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ci\",\"userId\":\"u-user\",\"expiresAt\":\"2026-12-31T00:00:00Z\"}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode createdData = body(created).path("data");
        String plaintext = createdData.path("plaintext").asText();
        JsonNode view = createdData.path("token");
        assertThat(plaintext).startsWith("sa_at_");
        assertThat(view.path("id").asText()).isNotBlank();
        assertThat(view.path("name").asText()).isEqualTo("ci");
        assertThat(view.path("prefix").asText()).isEqualTo(plaintext.substring(0, 14));
        assertThat(view.path("userId").asText()).isEqualTo("u-user");
        assertThat(view.path("userName").asText()).isEqualTo("Bob Member");
        assertThat(view.path("status").asText()).isEqualTo("active");
        assertThat(view.path("createdAt").asText()).isNotBlank();
        assertThat(view.path("expiresAt").asText()).isEqualTo("2026-12-31T00:00:00Z");
        assertThat(view.path("lastUsedAt").isNull()).isTrue();
        String id = view.path("id").asText();

        // Only the hash is stored; the list never carries the plaintext.
        assertThat(tokenStore.all()).singleElement().satisfies(stored -> {
            assertThat(stored.tokenHash()).hasSize(64).isEqualTo(sha256(plaintext));
            assertThat(stored.companyId()).isEqualTo("acme");
            assertThat(stored.createdBy()).isEqualTo("u-admin");
        });
        MvcResult listed = mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).session(session("u-admin")))
                .andExpect(status().isOk()).andReturn();
        String listJson = listed.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(listJson).doesNotContain(plaintext);
        JsonNode row = body(listed).path("data").get(0);
        assertThat(row.path("name").asText()).isEqualTo("ci");
        assertThat(row.path("prefix").asText()).isEqualTo(plaintext.substring(0, 14));
        assertThat(row.path("userName").asText()).isEqualTo("Bob Member");
        assertThat(row.path("status").asText()).isEqualTo("active");
        assertThat(row.has("plaintext")).isFalse();
        assertThat(row.has("tokenHash")).isFalse();

        // Using the token updates lastUsedAt, visible in the list.
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + plaintext))
                .andExpect(status().isOk());
        JsonNode afterUse = body(mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).session(session("u-admin")))
                .andExpect(status().isOk()).andReturn()).path("data").get(0);
        assertThat(afterUse.path("lastUsedAt").asText()).isNotBlank();

        // Revoking takes effect at once.
        JsonNode revoked = body(mvc.perform(post(ApiPaths.ADMIN_API_TOKENS + "/" + id + "/revoke")
                        .session(session("u-admin")))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(revoked.path("status").asText()).isEqualTo("revoked");
        assertThat(revoked.path("revokedAt").asText()).isNotBlank();
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + plaintext))
                .andExpect(status().isUnauthorized());
        JsonNode afterRevoke = body(mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).session(session("u-admin")))
                .andExpect(status().isOk()).andReturn()).path("data").get(0);
        assertThat(afterRevoke.path("status").asText()).isEqualTo("revoked");
    }

    @Test
    void createValidatesItsInput() throws Exception {
        for (String body : List.of(
                "{\"name\":\" \",\"userId\":\"u-user\"}",
                "{\"name\":\"ci\",\"userId\":\"\"}",
                "{\"name\":\"ci\",\"userId\":\"u-disabled\"}",
                "{\"name\":\"ci\",\"userId\":\"u-left\"}",
                "{\"name\":\"ci\",\"userId\":\"nobody\"}",
                "{\"name\":\"ci\",\"userId\":\"u-user\",\"expiresAt\":\"2025-01-01T00:00:00Z\"}")) {
            mvc.perform(post(ApiPaths.ADMIN_API_TOKENS).session(session("u-admin"))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(tokenStore.all()).isEmpty();
    }

    @Test
    void nonAdminsGet403AndATokenGrantsExactlyWhatItsUserHas() throws Exception {
        mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).session(session("u-user")))
                .andExpect(status().isForbidden());
        mvc.perform(post(ApiPaths.ADMIN_API_TOKENS).session(session("u-user"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ci\",\"userId\":\"u-user\"}"))
                .andExpect(status().isForbidden());

        String userToken = createToken("u-admin", "ci", "u-user", null);
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk());
        mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
        mvc.perform(post(ApiPaths.ADMIN_API_TOKENS).header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"userId\":\"u-user\"}"))
                .andExpect(status().isForbidden());
        String someId = tokenStore.all().get(0).id();
        mvc.perform(post(ApiPaths.ADMIN_API_TOKENS + "/" + someId + "/revoke")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        // A token bound to an admin is an admin: it can manage tokens, including creating another one.
        String adminToken = createToken("u-admin", "ops", "u-admin", null);
        mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        String second = createTokenWith("Authorization", "Bearer " + adminToken, "deploy", "u-user", null);
        assertThat(second).startsWith("sa_at_");
        assertThat(tokenStore.all()).hasSize(3);
    }

    @Test
    void aTokenWorksOnEveryTransportAndGivesTheSameAnswerAsTheCookie() throws Exception {
        String token = createToken("u-admin", "ci", "u-user", null);

        MvcResult viaCookie = mvc.perform(get("/api/v1/probe").session(session("u-user")))
                .andExpect(status().isOk()).andReturn();
        MvcResult viaBearer = mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        MvcResult viaHeader = mvc.perform(get("/api/v1/probe").header("X-Api-Token", token))
                .andExpect(status().isOk()).andReturn();
        MvcResult viaQuery = mvc.perform(get("/api/v1/probe").param("token", token))
                .andExpect(status().isOk()).andReturn();
        String expected = viaCookie.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(viaBearer.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(expected);
        assertThat(viaHeader.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(expected);
        assertThat(viaQuery.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(expected);
        assertThat(expected).contains("\"userId\":\"u-user\"").contains("\"company\":\"acme\"").contains("ROLE_USER");

        // File content download with the token in the query.
        MvcResult file = mvc.perform(get("/api/v1/files/f1/content").param("token", token))
                .andExpect(status().isOk()).andReturn();
        assertThat(file.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo("file:f1:u-user");

        // SSE with the token in the query.
        MvcResult stream = mvc.perform(get("/api/v1/events/stream").param("token", token))
                .andExpect(status().isOk()).andReturn();
        assertThat(stream.getResponse().getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        assertThat(stream.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("data: u-user");

        // WebSocket handshake endpoints (permitAll, credential check stays where it was): the query token resolves.
        for (String path : List.of(ApiPaths.WORKER_CONNECT, ApiPaths.WORKER_CONNECT_LEGACY)) {
            MvcResult handshake = mvc.perform(get(path).param("token", token))
                    .andExpect(status().isOk()).andReturn();
            assertThat(body(handshake).path("user").asText()).isEqualTo("u-user");
            assertThat(body(handshake).path("company").asText()).isEqualTo("acme");
        }
        // An invalid query token is still refused on those endpoints.
        mvc.perform(get(ApiPaths.WORKER_CONNECT).param("token", "sa_at_bogus"))
                .andExpect(status().isUnauthorized());
        // Without any credential the handshake endpoint behaves as before (its own TokenCheck decides).
        JsonNode anonymous = body(mvc.perform(get(ApiPaths.WORKER_CONNECT))
                .andExpect(status().isOk()).andReturn());
        assertThat(anonymous.path("user").isNull()).isTrue();
        assertThat(anonymous.path("company").isNull()).isTrue();
    }

    @Test
    void cookieSessionsAreUnchangedAndMissingCredentialsStillFail() throws Exception {
        mvc.perform(get("/api/v1/probe").session(session("u-user")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/probe"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(ApiPaths.ADMIN_API_TOKENS))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void revokedExpiredInvalidAndDisabledOrLeftUsersTokensAreRefused() throws Exception {
        String token = createToken("u-admin", "short", "u-user", "2026-01-01T00:00:10Z");
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        clock.advance(Duration.ofSeconds(11));
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        JsonNode expired = body(mvc.perform(get(ApiPaths.ADMIN_API_TOKENS).session(session("u-admin")))
                .andExpect(status().isOk()).andReturn()).path("data").get(0);
        assertThat(expired.path("status").asText()).isEqualTo("expired");

        String bogus = "sa_at_" + "not_a_real_token";
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + bogus))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/probe").header("X-Api-Token", bogus))
                .andExpect(status().isUnauthorized());

        String live = createToken("u-admin", "live", "u-user", null);
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + live))
                .andExpect(status().isOk());

        TenantContext.run("acme", () -> users.save(FakeUsers.user("u-user", "bob", "Bob Member", Set.of("USER"),
                false, null)));
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + live))
                .andExpect(status().isUnauthorized());

        TenantContext.run("acme", () -> users.save(FakeUsers.user("u-user", "bob", "Bob Member", Set.of("USER"),
                true, BASE)));
        mvc.perform(get("/api/v1/probe").header("Authorization", "Bearer " + live))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aNewEndpointGetsBothAuthMethodsWithoutAnyExtraWiring() throws Exception {
        String token = createToken("u-admin", "ci", "u-user", null);
        mvc.perform(get("/api/v1/probe-new").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/probe-new").session(session("u-user")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/probe-new"))
                .andExpect(status().isUnauthorized());
    }

    private String createToken(String actorId, String name, String userId, String expiresAt) throws Exception {
        return createTokenWith("session", actorId, name, userId, expiresAt);
    }

    private String createTokenWith(String kind, String credential, String name, String userId, String expiresAt)
            throws Exception {
        String payload = "{\"name\":\"" + name + "\",\"userId\":\"" + userId + "\""
                + (expiresAt == null ? "" : ",\"expiresAt\":\"" + expiresAt + "\"") + "}";
        var request = post(ApiPaths.ADMIN_API_TOKENS).contentType(MediaType.APPLICATION_JSON).content(payload);
        if ("session".equals(kind)) {
            request.session(session(credential));
        } else {
            request.header("Authorization", credential);
        }
        MvcResult result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        return body(result).path("data").path("plaintext").asText();
    }

    private MockHttpSession session(String userId) {
        User user = users.inAcme(userId);
        List<GrantedAuthority> authorities = AuthorityUtils.createAuthorityList(
                AppUserDetailsService.authorities(user.roles()));
        TenantUser principal = new TenantUser(user.id(), "acme", user.username(), "", user.enabled(), authorities);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String sha256(String text) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
