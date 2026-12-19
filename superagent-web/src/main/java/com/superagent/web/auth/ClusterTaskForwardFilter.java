package com.superagent.web.auth;

import com.superagent.api.ApiPaths;
import com.superagent.cluster.ClusterJobs;
import com.superagent.cluster.ClusterNodeService;
import com.superagent.core.cluster.ClusterLease;
import com.superagent.core.cluster.ClusterLeaseStore;
import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * Tasks run on one router: the holder of the task scheduler's lease (their session pool, queues and running turns are
 * in its memory; docs/prd/superagent-cluster.html §13). A task request that reaches another router is passed on to it
 * as the same user, and its answer handed back as it came. On a single node, or while this router holds the lease,
 * nothing changes.
 */
class ClusterTaskForwardFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ClusterTaskForwardFilter.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    /** Not passed on: the transport's own, and the user's session (the holder knows the user by the headers). */
    private static final Set<String> HOP = Set.of("host", "connection", "content-length", "cookie", "transfer-encoding",
            "upgrade", "expect", "keep-alive", "te", "trailer", ClusterPeers.SECRET.toLowerCase(),
            ClusterPeers.USER.toLowerCase(), ClusterPeers.COMPANY.toLowerCase());

    private final String secret;
    /** The cluster secret goes with every passed-on request: plain http only when the operator allowed it. */
    private final boolean plainAllowed;
    private final ClusterNodeService nodes;
    private final ClusterLeaseStore leases;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    ClusterTaskForwardFilter(String secret, ClusterNodeService nodes, ClusterLeaseStore leases) {
        this(secret, false, nodes, leases);
    }

    ClusterTaskForwardFilter(String secret, boolean plainAllowed, ClusterNodeService nodes, ClusterLeaseStore leases) {
        this.secret = secret;
        this.plainAllowed = plainAllowed;
        this.nodes = nodes;
        this.leases = leases;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return secret == null || secret.isBlank() || nodes == null || leases == null
                || request.getHeader(ClusterPeers.SECRET) != null // passed on already: never again
                || !(path.equals(ApiPaths.TASKS) || path.startsWith(ApiPaths.TASKS + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        Optional<String> company = TenantContext.current();
        Optional<String> holder = auth == null || !auth.isAuthenticated() || company.isEmpty() ? Optional.empty()
                : holderElsewhere();
        if (holder.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        forward(holder.get(), request, response, auth.getName(), company.get());
    }

    /** The address of the router holding the task lease, when that is another router that's online. */
    Optional<String> holderElsewhere() {
        Optional<ClusterLease> lease = leases.find(ClusterJobs.TASK_SCHEDULER);
        if (lease.isEmpty() || !lease.get().expiresAt().isAfter(Instant.now())
                || lease.get().owner().equals(nodes.nodeId())) {
            return Optional.empty();
        }
        return nodes.routers().stream().filter(n -> n.nodeId().equals(lease.get().owner()))
                .map(ClusterNode::address).filter(a -> a != null && !a.isBlank()).findFirst()
                .map(a -> a.strip().replaceAll("/+$", ""));
    }

    private static boolean loopback(String base) {
        String host = URI.create(base).getHost();
        return "127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host) || "[::1]".equals(host);
    }

    private void forward(String base, HttpServletRequest request, HttpServletResponse response, String user,
                         String company) throws IOException {
        if (!base.startsWith("https://") && !plainAllowed && !loopback(base)) {
            log.warn("task router {} isn't https and superagent.cluster.allow-plain is off: not passing the request on", base);
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "任务所在节点的地址不是 https，未开启 superagent.cluster.allow-plain，请求没有转发");
            return;
        }
        String query = request.getQueryString();
        URI target = URI.create(base + request.getRequestURI() + (query == null ? "" : "?" + query));
        HttpRequest.Builder out = HttpRequest.newBuilder(target).timeout(TIMEOUT);
        for (String name : java.util.Collections.list(request.getHeaderNames())) {
            if (!HOP.contains(name.toLowerCase())) {
                for (String v : java.util.Collections.list(request.getHeaders(name))) {
                    out.header(name, v);
                }
            }
        }
        out.header(ClusterPeers.SECRET, secret).header(ClusterPeers.USER, user).header(ClusterPeers.COMPANY, company);
        byte[] body = request.getInputStream().readAllBytes();
        out.method(request.getMethod(), body.length == 0 ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body));
        HttpResponse<InputStream> answer;
        try {
            answer = http.send(out.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted passing a task request to " + base, e);
        } catch (IOException e) {
            log.warn("task request couldn't be passed to the scheduling router {}: {}", base, e.getMessage());
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "任务所在的节点暂时连不上，请稍后再试");
            return;
        }
        response.setStatus(answer.statusCode());
        answer.headers().map().forEach((name, values) -> {
            if (!HOP.contains(name.toLowerCase()) && !name.startsWith(":")) {
                values.forEach(v -> response.addHeader(name, v));
            }
        });
        try (InputStream in = answer.body()) {
            in.transferTo(response.getOutputStream());
        }
    }
}
