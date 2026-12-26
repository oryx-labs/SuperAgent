package com.superagent.web.auth;

import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.apitoken.ApiTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * An open API token presented instead of a session cookie: {@code Authorization: Bearer sa_at_…},
 * {@code X-Api-Token: …} or {@code ?token=sa_at_…} (for SSE, file downloads and WebSocket handshakes, where a
 * header is hard to set). It resolves to the user and company the token is bound to, granted exactly what signing
 * in as that user grants them, for this request only (no session). Unknown, expired, revoked tokens and tokens of
 * disabled or departed users get 401.
 *
 * <p>Only {@code sa_at_}-prefixed credentials are treated as open API tokens: other Bearer values (a Worker's
 * handshake), {@code X-MCP-Token} and {@code X-Automation-Token} pass through untouched to their own checks.
 */
class ApiTokenFilter extends OncePerRequestFilter {

    private static final String PREFIX = ApiTokenService.PREFIX;

    private final ApiTokenService tokens;

    ApiTokenFilter(ApiTokenService tokens) {
        this.tokens = tokens;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String plaintext = tokenOf(request);
        if (plaintext == null) {
            chain.doFilter(request, response);
            return;
        }
        Optional<ApiTokenService.Authenticated> found = tokens.authenticate(plaintext);
        if (found.isEmpty()) {
            unauthorized(response);
            return;
        }
        ApiTokenService.Authenticated auth = found.get();
        String company = auth.token().companyId();
        TenantUser principal = TenantContext.call(company, () -> TenantUser.of(auth.user(), company));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                principal.getAuthorities()));
        SecurityContext before = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
        // On an exception the token's identity stays in place for the security handlers outside this filter (a
        // denied call answers 403 rather than 401); SecurityContextHolderFilter clears it when the request ends.
        SecurityContextHolder.setContext(before);
    }

    /** The API token a request presents, or null when it presents none. */
    static String tokenOf(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String value = header.substring(7).trim();
            if (value.startsWith(PREFIX)) {
                return value;
            }
        }
        String api = request.getHeader("X-Api-Token");
        if (api != null && !api.isBlank()) {
            return api.trim();
        }
        String query = request.getParameter("token");
        if (query != null && query.startsWith(PREFIX)) {
            return query;
        }
        return null;
    }

    private static void unauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":\"unauthorized\",\"message\":\"无效或已过期的 API Token\"}");
    }
}
