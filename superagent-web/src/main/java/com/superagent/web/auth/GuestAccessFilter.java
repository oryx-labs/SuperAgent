package com.superagent.web.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * An external collaborator (GUEST) works in the projects they were invited to and nowhere else: the company's inbox,
 * connectors, automations, directory and administration are not theirs. What they may open is still scoped by
 * ownership inside each service (they only see agents, tasks and files they or their projects own).
 */
class GuestAccessFilter extends OncePerRequestFilter {

    private static final List<String> ALLOWED = List.of(
            "/api/v1/auth/", "/api/v1/meta", "/api/v1/branding", "/api/v1/account/", "/api/v1/directory/",
            "/api/v1/projects", "/api/v1/files", "/api/v1/agents", "/api/v1/tasks");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth != null && auth.getPrincipal() instanceof TenantUser)
                || auth.getAuthorities().stream().noneMatch(a -> "ROLE_GUEST".equals(a.getAuthority()))
                || allowed(request.getRequestURI(), request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":\"guest_forbidden\",\"message\":\"外部协作者只能访问受邀的项目\"}");
    }

    static boolean allowed(String uri, String method) {
        if (ALLOWED.stream().anyMatch(uri::startsWith)) {
            return true;
        }
        // The defaults are read while rendering an agent's model; changing them stays with administrators.
        return "/api/v1/settings".equals(uri) && "GET".equals(method);
    }
}
