package com.superagent.web.auth;

import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.TenantContext;
import com.superagent.permission.PermissionService;
import com.superagent.permission.ResourceTypeRegistry;
import com.superagent.permission.SubjectResolver;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Admin areas answer to the company's permissions: rules narrow what an admin may do; the permission page stays open. */
class AdminAreaFilterTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    private final Map<String, PermissionRule> rules = new LinkedHashMap<>();
    private final SubjectResolver subjects = mock(SubjectResolver.class);
    private PermissionService permissions;
    private AdminAreaFilter filter;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        ResourceTypeRegistry types = new ResourceTypeRegistry();
        types.register(new AdminAreas().adminAreaResourceType());
        permissions = new PermissionService(types, new PermissionRuleStore() {
            @Override public List<PermissionRule> list() { return List.copyOf(rules.values()); }
            @Override public Optional<PermissionRule> find(String id) { return Optional.ofNullable(rules.get(id)); }
            @Override public PermissionRule save(PermissionRule r) { rules.put(r.id(), r); return r; }
            @Override public void delete(String id) { rules.remove(id); }
        }, new PermissionProviderStore() {
            @Override public Optional<PermissionProviderConfig> find() { return Optional.empty(); }
            @Override public PermissionProviderConfig save(PermissionProviderConfig c) { return c; }
        });
        filter = new AdminAreaFilter(permissions, subjects);
        when(subjects.resolve("ada")).thenReturn(new Subject("ada", Set.of("ADMIN"), Set.of("d1")));
        when(subjects.resolve("bob")).thenReturn(new Subject("bob", Set.of("USER"), Set.of()));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signIn(String userId, String... roles) {
        TenantUser user = new TenantUser(userId, "acme", userId, "", true, AuthorityUtils.createAuthorityList(roles));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private int call(String method, String uri) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRequestURI(uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicInteger passed = new AtomicInteger();
        FilterChain chain = (req, res) -> passed.incrementAndGet();
        filter.doFilter(request, response, chain);
        return passed.get() == 1 ? 200 : response.getStatus();
    }

    @Test
    void requestsFallInTheirAdminArea() {
        assertThat(AdminAreas.areaOf("/api/v1/users/u1", "PUT")).isEqualTo("users");
        assertThat(AdminAreas.areaOf("/api/v1/org/departments", "POST")).isEqualTo("org");
        assertThat(AdminAreas.areaOf("/api/v1/admin/api-keys/k1", "DELETE")).isEqualTo("api-keys");
        assertThat(AdminAreas.areaOf("/api/v1/settings/login", "GET")).isEqualTo("settings");
        assertThat(AdminAreas.areaOf("/api/v1/workers", "GET")).isEqualTo("workers");
        assertThat(AdminAreas.areaOf("/api/v1/connectors/c1", "PUT")).isEqualTo("connectors");
        // Open to everyone, or never gated by the engine:
        assertThat(AdminAreas.areaOf("/api/v1/settings", "GET")).isNull();
        assertThat(AdminAreas.areaOf("/api/v1/connectors", "GET")).isNull();
        assertThat(AdminAreas.areaOf("/api/v1/connectors/c1/tools", "GET")).isNull();
        assertThat(AdminAreas.areaOf("/api/v1/connectors/c1/token", "PUT")).isNull();
        assertThat(AdminAreas.areaOf("/api/v1/admin/permission/rules", "POST")).isNull();
        assertThat(AdminAreas.areaOf("/api/v1/tasks", "GET")).isNull();
        assertThat(AdminAreas.actionOf("GET")).isEqualTo("read");
        assertThat(AdminAreas.actionOf("DELETE")).isEqualTo("write");
    }

    @Test
    void anAdminPassesByDefaultUntilARuleNarrowsIt() throws Exception {
        signIn("ada", "ROLE_ADMIN");
        assertThat(call("GET", "/api/v1/admin/api-keys")).isEqualTo(200);
        assertThat(call("PUT", "/api/v1/users/u1")).isEqualTo(200);

        // Admins of department d1 may read API keys but not change them.
        rules.put("r1", new PermissionRule("r1", "acme", AdminAreas.TYPE, "write", "api-keys",
                PermissionRule.SUBJECT_DEPARTMENT, "d1", PermissionRule.DENY, "owner", NOW, NOW));
        permissions.invalidate("acme");
        assertThat(call("GET", "/api/v1/admin/api-keys")).isEqualTo(200);
        assertThat(call("POST", "/api/v1/admin/api-keys")).isEqualTo(403);
        assertThat(call("PUT", "/api/v1/users/u1")).isEqualTo(200);

        // A deny on every area still leaves the permission page reachable, so it can be undone.
        rules.put("r2", new PermissionRule("r2", "acme", AdminAreas.TYPE, "*", "*", PermissionRule.SUBJECT_ALL, "",
                PermissionRule.DENY, "owner", NOW, NOW));
        permissions.invalidate("acme");
        assertThat(call("GET", "/api/v1/users")).isEqualTo(403);
        assertThat(call("DELETE", "/api/v1/admin/permission/rules/r2")).isEqualTo(200);
    }

    @Test
    void aMemberIsDeniedByDefaultAndAFailureDenies() throws Exception {
        signIn("bob", "ROLE_USER");
        assertThat(call("GET", "/api/v1/admin/api-keys")).isEqualTo(403);
        assertThat(call("GET", "/api/v1/tasks")).as("not an admin area").isEqualTo(200);

        signIn("ghost", "ROLE_ADMIN"); // the resolver doesn't know them: the check fails, so it denies
        when(subjects.resolve("ghost")).thenThrow(new IllegalStateException("boom"));
        assertThat(call("GET", "/api/v1/admin/api-keys")).isEqualTo(403);
    }
}
