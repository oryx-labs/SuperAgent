package com.superagent.web.auth;

import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.UserStore;
import com.superagent.platform.tenant.CompanyService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * A request another router of the cluster passed on (docs/prd/superagent-cluster.html §13): with the cluster secret,
 * it runs as the user it names in that user's company, granted exactly what signing in grants them, for this request
 * only (no session). Without the secret the headers mean nothing.
 */
class ClusterPeerFilter extends OncePerRequestFilter {

    private final String secret;
    private final UserStore users;
    private final CompanyService companies;

    ClusterPeerFilter(String secret, UserStore users, CompanyService companies) {
        this.secret = secret;
        this.users = users;
        this.companies = companies;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String given = request.getHeader(ClusterPeers.SECRET);
        if (given == null) {
            chain.doFilter(request, response);
            return;
        }
        String userId = request.getHeader(ClusterPeers.USER);
        String company = request.getHeader(ClusterPeers.COMPANY);
        if (!ClusterPeers.secretMatches(secret, given) || userId == null || company == null) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        var user = TenantContext.call(company, () -> users.findById(userId)).filter(com.superagent.core.user.User::enabled);
        if (user.isEmpty()) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        TenantUser principal = TenantContext.call(company, () -> TenantUser.of(user.get(), company, companies));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                principal.getAuthorities()));
        SecurityContext before = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(context);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }
}
