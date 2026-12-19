package com.superagent.web.auth;

import com.superagent.cluster.ClusterNodeService;
import com.superagent.core.cluster.ClusterLease;
import com.superagent.core.cluster.ClusterLeaseStore;
import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.platform.tenant.CompanyService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tasks run on the router holding the task scheduler's lease: another router passes a task request on as the same
 * user, and the holder takes it as that user only with the cluster secret.
 */
class ClusterForwardTest {

    private static final String SECRET = "s3cret";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void aTaskRequestOnAnotherRouterIsPassedToTheHolderAsTheSameUser() throws Exception {
        HttpServer holder = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<Map<String, String>> seen = new AtomicReference<>();
        holder.createContext("/api/v1/tasks", x -> {
            seen.set(Map.of("method", x.getRequestMethod(), "path", x.getRequestURI().toString(),
                    "secret", String.valueOf(x.getRequestHeaders().getFirst(ClusterPeers.SECRET)),
                    "user", String.valueOf(x.getRequestHeaders().getFirst(ClusterPeers.USER)),
                    "company", String.valueOf(x.getRequestHeaders().getFirst(ClusterPeers.COMPANY)),
                    "cookie", String.valueOf(x.getRequestHeaders().getFirst("Cookie")),
                    "body", new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] out = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(202, out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        holder.start();
        try {
            Instant now = Instant.now();
            ClusterNodeStore nodeStore = mock(ClusterNodeStore.class);
            when(nodeStore.list()).thenReturn(List.of(
                    new ClusterNode("r1", "router", "http://127.0.0.1:1", null, now, now, false),
                    new ClusterNode("r2", "router", "http://127.0.0.1:" + holder.getAddress().getPort(), null, now, now, false)));
            ClusterNodeService nodes = new ClusterNodeService(nodeStore, "r1", "router", "http://127.0.0.1:1", "", 5000,
                    15000);
            ClusterLeaseStore leases = mock(ClusterLeaseStore.class);
            when(leases.find("job:task-scheduler")).thenReturn(Optional.of(
                    new ClusterLease("job:task-scheduler", "r2", 3, now.plusSeconds(60), now)));
            ClusterTaskForwardFilter filter = new ClusterTaskForwardFilter(SECRET, nodes, leases);

            signIn("u1", "acme");
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/tasks/t1/stop");
            request.setQueryString("why=now");
            request.addHeader("Cookie", "SESSION=abc");
            request.setContent("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(request, response, chain);

            assertThat(chain.getRequest()).as("not handled here").isNull();
            assertThat(response.getStatus()).isEqualTo(202);
            assertThat(response.getContentAsString()).isEqualTo("{\"ok\":true}");
            assertThat(seen.get()).containsEntry("method", "POST").containsEntry("path", "/api/v1/tasks/t1/stop?why=now")
                    .containsEntry("secret", SECRET).containsEntry("user", "u1").containsEntry("company", "acme")
                    .containsEntry("cookie", "null").containsEntry("body", "{\"a\":1}");

            // This router holding the lease (or no lease at all): handled here.
            when(leases.find("job:task-scheduler")).thenReturn(Optional.of(
                    new ClusterLease("job:task-scheduler", "r1", 4, now.plusSeconds(60), now)));
            MockFilterChain here = new MockFilterChain();
            filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/tasks/t1/stop"), new MockHttpServletResponse(), here);
            assertThat(here.getRequest()).isNotNull();

            // A holder reached over plain http (not this machine): the secret isn't sent unless plain was allowed.
            ClusterNodeStore lan = mock(ClusterNodeStore.class);
            when(lan.list()).thenReturn(List.of(new ClusterNode("r2", "router", "http://10.0.0.9:18080", null, now, now, false)));
            when(leases.find("job:task-scheduler")).thenReturn(Optional.of(
                    new ClusterLease("job:task-scheduler", "r2", 5, now.plusSeconds(60), now)));
            ClusterTaskForwardFilter strict = new ClusterTaskForwardFilter(SECRET,
                    new ClusterNodeService(lan, "r1", "router", "https://r1.example", "", 5000, 15000), leases);
            MockHttpServletResponse refused = new MockHttpServletResponse();
            MockFilterChain notSent = new MockFilterChain();
            strict.doFilter(new MockHttpServletRequest("POST", "/api/v1/tasks/t1/stop"), refused, notSent);
            assertThat(refused.getStatus()).isEqualTo(503);
            assertThat(notSent.getRequest()).isNull();

            // Not a task request: never passed on.
            when(leases.find("job:task-scheduler")).thenReturn(Optional.of(
                    new ClusterLease("job:task-scheduler", "r2", 5, now.plusSeconds(60), now)));
            MockFilterChain other = new MockFilterChain();
            filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/agents/a1/chat"), new MockHttpServletResponse(), other);
            assertThat(other.getRequest()).isNotNull();
        } finally {
            holder.stop(0);
        }
    }

    @Test
    void theHolderTakesAPassedOnRequestAsTheUserOnlyWithTheSecret() throws Exception {
        UserStore users = mock(UserStore.class);
        User u1 = new User("u1", "ada", "Ada", Set.of("ADMIN"), true, null, null, null, null, Instant.now(), Instant.now(),
                false, null, null, null);
        when(users.findById("u1")).thenReturn(Optional.of(u1));
        CompanyStore companyStore = mock(CompanyStore.class);
        when(companyStore.find("acme")).thenReturn(Optional.of(new Company("acme", "Acme", true, null, Instant.now(),
                Instant.now())));
        ClusterPeerFilter filter = new ClusterPeerFilter(SECRET, users, new CompanyService(companyStore, e -> { }));

        AtomicReference<Object> principal = new AtomicReference<>();
        jakarta.servlet.FilterChain capture = (req, res) ->
                principal.set(SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/tasks/t1/stop");
        request.addHeader(ClusterPeers.SECRET, SECRET);
        request.addHeader(ClusterPeers.USER, "u1");
        request.addHeader(ClusterPeers.COMPANY, "acme");
        filter.doFilter(request, new MockHttpServletResponse(), capture);
        assertThat(principal.get()).isInstanceOfSatisfying(TenantUser.class, t -> {
            assertThat(t.getUsername()).isEqualTo("u1");
            assertThat(t.companyId()).isEqualTo("acme");
            assertThat(t.getAuthorities()).extracting(Object::toString).contains("ROLE_ADMIN");
        });
        assertThat(SecurityContextHolder.getContext().getAuthentication()).as("for that request only").isNull();

        MockHttpServletRequest wrong = new MockHttpServletRequest("POST", "/api/v1/tasks/t1/stop");
        wrong.addHeader(ClusterPeers.SECRET, "guess");
        wrong.addHeader(ClusterPeers.USER, "u1");
        wrong.addHeader(ClusterPeers.COMPANY, "acme");
        MockHttpServletResponse refused = new MockHttpServletResponse();
        MockFilterChain untouched = new MockFilterChain();
        filter.doFilter(wrong, refused, untouched);
        assertThat(refused.getStatus()).isEqualTo(401);
        assertThat(untouched.getRequest()).isNull();
    }

    private static void signIn(String user, String company) {
        TenantUser principal = new TenantUser(user, company, user, "", true, List.of());
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        TenantContext.set(company);
    }
}
