package com.superagent.web.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.permission.PermissionService;
import com.superagent.permission.SubjectResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

/**
 * Admin requests also go through the company's permissions (built-in rules or its own permission system): an
 * administrator may be denied an area by a rule. Runs after the role check and the company context; anything that
 * fails while deciding denies.
 */
class AdminAreaFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AdminAreaFilter.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final PermissionService permissions;
    private final SubjectResolver subjects;

    AdminAreaFilter(PermissionService permissions, SubjectResolver subjects) {
        this.permissions = permissions;
        this.subjects = subjects;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return permissions == null || subjects == null
                || AdminAreas.areaOf(request.getRequestURI(), request.getMethod()) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof TenantUser user)) {
            chain.doFilter(request, response); // not signed in: the role check has already answered
            return;
        }
        String area = AdminAreas.areaOf(request.getRequestURI(), request.getMethod());
        String action = AdminAreas.actionOf(request.getMethod());
        Decision decision;
        try {
            Subject subject = subjects.resolve(user.getUsername());
            decision = permissions.check(new PermissionRequest(subject, action,
                    new ResourceRef(AdminAreas.TYPE, area)));
        } catch (RuntimeException e) {
            log.warn("admin area check failed for {} {}: {}", action, area, e.toString());
            deny(response, "权限判定失败，已拒绝");
            return;
        }
        if (!decision.allowed()) {
            deny(response, "没有权限操作「" + area + "」：" + decision.reason());
            return;
        }
        chain.doFilter(request, response);
    }

    private static void deny(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(JSON.writeValueAsString(Map.of("code", "permission_denied", "message", message)));
    }
}
