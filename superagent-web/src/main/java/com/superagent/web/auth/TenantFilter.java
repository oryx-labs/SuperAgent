package com.superagent.web.auth;

import com.superagent.core.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Runs each signed-in request as the company its user signed in to (carried on the principal). Unauthenticated
 * endpoints that still touch company data (the MCP endpoint, automation triggers) set the company themselves from
 * what authenticates them.
 */
class TenantFilter extends OncePerRequestFilter {

    /** The client's address, not the proxy in front of it. */
    private static String clientIp(jakarta.servlet.http.HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).strip();
        }
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? null : remote;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String company = auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof TenantUser u
                ? u.companyId() : null;
        if (company == null) {
            chain.doFilter(request, response);
            return;
        }
        TenantContext.set(company);
        com.superagent.core.audit.AuditContext.set(new com.superagent.core.audit.AuditContext.Origin(
                clientIp(request), request.getHeader("User-Agent")));
        try {
            chain.doFilter(request, response);
        } finally {
            com.superagent.core.audit.AuditContext.clear();
            TenantContext.clear();
        }
    }
}
