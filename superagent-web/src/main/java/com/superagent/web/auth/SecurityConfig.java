package com.superagent.web.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.api.ApiPaths;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.UserStore;
import com.superagent.platform.mfa.MfaService;
import com.superagent.platform.settings.LoginSettingsService;
import com.superagent.platform.user.AccountService;
import com.superagent.platform.user.PhoneLoginService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.session.HttpSessionEventPublisher;

import java.io.IOException;
import java.util.Map;

/**
 * Session-cookie security for the whole platform. Everything is authenticated
 * except the login page, static assets, health/meta, the auth endpoints, the SSO
 * callbacks, and {@code /mcp} (which is gated by its own token). Connectors and
 * user management are admin-only.
 *
 * <p>Login is form-based but answers with JSON so the SPA can drive it; an
 * unauthenticated API call gets 401 while a page load is redirected to /login.
 * CSRF is disabled (token-less JSON API); the session cookie is {@code SameSite=Lax}
 * (set in application.yml) as the baseline mitigation.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final ObjectMapper mapper = new ObjectMapper();

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    /** Session timeouts and sign-outs reach the registry, so a device list never lists a session that is gone. */
    @Bean
    static HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, AccountService account, UserStore users,
                                    com.superagent.platform.settings.AuditService audit,
                                    LoginAttempts attempts, SessionRegistry sessionRegistry,
                                    SessionDirectory sessions, MfaService mfa, MfaChallenges challenges,
                                    LoginSettingsService loginSettings,
                                    org.springframework.beans.factory.ObjectProvider<com.superagent.cluster.ClusterNodeService> clusterNodes,
                                    org.springframework.beans.factory.ObjectProvider<com.superagent.core.cluster.ClusterLeaseStore> clusterLeases,
                                    com.superagent.platform.tenant.CompanyService companies,
                                    org.springframework.beans.factory.ObjectProvider<com.superagent.platform.apitoken.ApiTokenService> apiTokens,
                                    org.springframework.beans.factory.ObjectProvider<com.superagent.permission.PermissionService> permissions,
                                    org.springframework.beans.factory.ObjectProvider<com.superagent.permission.SubjectResolver> subjects,
                                    @org.springframework.beans.factory.annotation.Value("${superagent.cluster.secret:}") String clusterSecret,
                                    @org.springframework.beans.factory.annotation.Value("${superagent.cluster.allow-plain:false}") boolean clusterPlain)
            throws Exception {
        http
                .addFilterBefore(new OrgLoginFilter(), UsernamePasswordAuthenticationFilter.class)
                // A request another router passed on (cluster secret): its user, for this request only.
                .addFilterBefore(new ClusterPeerFilter(clusterSecret, users), AuthorizationFilter.class);
        // An open API token instead of a session cookie: its user and company, for this request only.
        com.superagent.platform.apitoken.ApiTokenService tokenService = apiTokens.getIfAvailable();
        if (tokenService != null) {
            http.addFilterBefore(new ApiTokenFilter(tokenService), AuthorizationFilter.class);
        }
        http
                .addFilterAfter(new TenantFilter(), AuthorizationFilter.class)
                .addFilterAfter(new PasswordChangeFilter(account), TenantFilter.class)
                .addFilterAfter(new GuestAccessFilter(), PasswordChangeFilter.class)
                // Admin areas also answer to the company's permissions (rules can narrow what an admin may do).
                .addFilterAfter(new AdminAreaFilter(permissions.getIfAvailable(), subjects.getIfAvailable()),
                        GuestAccessFilter.class)
                // Task requests go to the router that runs tasks (the task scheduler lease's holder).
                .addFilterAfter(new ClusterTaskForwardFilter(clusterSecret, clusterPlain, clusterNodes.getIfAvailable(),
                        clusterLeases.getIfAvailable()), AdminAreaFilter.class)
                .csrf(csrf -> csrf.disable())
                // The Files drawer shows a PDF in a frame of this same site; other sites still can't frame any page.
                .headers(h -> h.frameOptions(f -> f.sameOrigin()))
                .authorizeHttpRequests(auth -> auth
                        // sendError() ERROR-dispatches to /error; without this, Security redirects that to /login (302),
                        // which breaks clients that expect the real 4xx.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/login", "/login.html", "/login.css", "/login.js", "/app.css", "/js/**",
                                "/fonts/**", "/oryxwork-logo.png", "/favicon.ico", "/error").permitAll()
                        .requestMatchers("/api/v1/meta", "/actuator/health", "/api/v1/branding/logo",
                                "/api/v1/branding/custom").permitAll()
                        .requestMatchers("/api/v1/auth/login", "/api/v1/auth/phone/code", "/api/v1/auth/phone/login",
                                "/api/v1/auth/password/reset", "/api/v1/auth/invitations/**",
                                "/api/v1/auth/sso/**", "/api/v1/auth/mfa/**",
                                "/api/v1/auth/login-options").permitAll()
                        // Anyone may register an organization, where the server allows it.
                        .requestMatchers(HttpMethod.POST, "/api/v1/orgs").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/orgs/registration").permitAll()
                        .requestMatchers("/oauth2/**", "/login/oauth2/**", "/api/v1/auth/wechat/**").permitAll()
                        .requestMatchers("/mcp").permitAll() // gated by X-MCP-Token in McpController
                        .requestMatchers(ApiPaths.WORKER_CONNECT, ApiPaths.WORKER_CONNECT_LEGACY).permitAll() // a Worker's token, checked at the handshake
                        .requestMatchers(ApiPaths.WORKER_TRANSFER + "/**").permitAll() // a Worker's token, checked per request
                        .requestMatchers(ApiPaths.WORKER_ROUTERS).permitAll() // a Worker's credential, checked per request
                        .requestMatchers("/worker-api/**").permitAll() // a run's own token, checked per request
                        .requestMatchers(ApiPaths.WORKERS, ApiPaths.WORKERS + "/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/wecom/callback/**").permitAll() // signature-checked per company
                        .requestMatchers(ApiPaths.CHANNELS + "/**").permitAll() // each channel checks its own signature
                        .requestMatchers(ApiPaths.NOTIFICATIONS + "/ack/**").permitAll() // the random delivery id is the proof
                        .requestMatchers(ApiPaths.ALERT_INBOUND + "/**").permitAll() // the token in the path names the company
                        .requestMatchers(ApiPaths.ORG_SYNC_CALLBACK + "/**").permitAll() // verified per provider and company
                        // External callers: gated by the automation's own X-Automation-Token in AutomationService.
                        .requestMatchers(HttpMethod.POST, "/api/v1/automations/*/trigger").permitAll()
                        .requestMatchers("/api/v1/users/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/org", "/api/v1/org/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/providers/**").hasRole("ADMIN") // runs install commands on the host
                        // Everyone sees the connectors and manages their own authorization (a personal token,
                        // an OAuth handshake, a Feishu bind code); adding, editing and removing stay with admins.
                        .requestMatchers(HttpMethod.GET, "/api/v1/connectors", "/api/v1/connectors/*/tools").authenticated()
                        .requestMatchers("/api/v1/connectors/*/token", "/api/v1/connectors/*/bind-code",
                                "/api/v1/oauth/**").authenticated()
                        .requestMatchers("/api/v1/connectors/**").hasRole("ADMIN")
                        // Everyone reads the defaults (e.g. to show an agent's effective model); only admins change them.
                        .requestMatchers(HttpMethod.GET, "/api/v1/settings").authenticated()
                        .requestMatchers("/api/v1/settings/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginProcessingUrl("/api/v1/auth/login")
                        .successHandler(successHandler(users, audit, attempts, sessions, mfa, sessionRegistry,
                                challenges, loginSettings))
                        .failureHandler(failureHandler(attempts, audit, companies)))
                .logout(logout -> logout
                        .logoutUrl("/api/v1/auth/logout")
                        .logoutSuccessHandler((req, res, auth) -> res.setStatus(HttpStatus.OK.value())))
                // Tracked, not limited: the device list and signing a device out need every session known.
                // A session signed out from elsewhere (disabled, password or roles changed, a device revoked) answers
                // like any signed-out request: Spring's default is a 200 with a plain-text note the UI can't read.
                .sessionManagement(sm -> sm.maximumSessions(-1).sessionRegistry(sessionRegistry)
                        .expiredSessionStrategy(e -> entryPoint().commence(e.getRequest(), e.getResponse(), null)))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(entryPoint()));
        return http.build();
    }

    private AuthenticationSuccessHandler successHandler(UserStore users, com.superagent.platform.settings.AuditService audit,
                                                        LoginAttempts attempts, SessionDirectory sessions,
                                                        MfaService mfa, SessionRegistry sessionRegistry,
                                                        MfaChallenges challenges, LoginSettingsService loginSettings) {
        return (request, response, authentication) -> {
            HttpSession session = request.getSession(true);
            session.setAttribute(AuthController.SESSION_LOGIN_METHOD, PhoneLoginService.METHOD_PASSWORD);
            if (authentication.getPrincipal() instanceof TenantUser u) {
                attempts.succeeded(u.companyId(), u.loginName());
                boolean hasMfa = mfa != null
                        && TenantContext.call(u.companyId(), () -> mfa.enabled(u.getUsername()));
                boolean mfaForced = loginSettings != null
                        && TenantContext.call(u.companyId(), loginSettings::mfaForced);
                if (hasMfa || mfaForced) {
                    // The password was right; the session must not count until the second factor is in place.
                    sessionRegistry.removeSessionInformation(session.getId());
                    session.removeAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
                    SecurityContextHolder.clearContext();
                    challenges.start(session, u.companyId(), u.getUsername(), u.loginName(),
                            PhoneLoginService.METHOD_PASSWORD,
                            hasMfa ? MfaChallenges.VERIFY : MfaChallenges.ENROLL);
                    writeJson(response, HttpStatus.OK,
                            hasMfa ? Map.of("mfaRequired", true) : Map.of("mfaEnrollRequired", true));
                    return;
                }
                sessions.record(session.getId(), u.getUsername(), u.companyId(),
                        SessionDirectory.deviceOf(request.getHeader("User-Agent")), clientIp(request));
                TenantContext.run(u.companyId(), () -> {
                    users.recordLastLoginMethod(u.getUsername(), PhoneLoginService.METHOD_PASSWORD);
                    audit.recordLogin(u.getUsername(), u.loginName(), PhoneLoginService.METHOD_PASSWORD, true, null);
                });
            }
            writeJson(response, HttpStatus.OK, Map.of(
                    "userId", authentication.getName(),
                    "username", authentication.getPrincipal() instanceof TenantUser u ? u.loginName() : authentication.getName(),
                    "roles", roles(authentication),
                    "loginMethod", PhoneLoginService.METHOD_PASSWORD));
        };
    }

    /**
     * Counts the failure (five lock the account for a quarter of an hour) and audits it in the company it was for
     * (an unknown organization has no audit to write to); the client learns nothing.
     */
    static AuthenticationFailureHandler failureHandler(LoginAttempts attempts,
                                                       com.superagent.platform.settings.AuditService audit,
                                                       com.superagent.platform.tenant.CompanyService companies) {
        return (request, response, exception) -> {
            String key = request.getParameter("username");
            int at = key == null ? -1 : key.indexOf(AppUserDetailsService.KEY_SEPARATOR);
            String org = at > 0 ? key.substring(0, at).strip().toLowerCase(java.util.Locale.ROOT) : "";
            String user = at > 0 ? key.substring(at + 1).strip() : (key == null ? "" : key.strip());
            if (at > 0) {
                attempts.failed(org, user);
                companies.enabledCompany(org).ifPresent(company -> TenantContext.run(company, () ->
                        audit.recordLogin(user, user, PhoneLoginService.METHOD_PASSWORD, false,
                                "reason=" + exception.getClass().getSimpleName())));
            }
            writeJson(response, HttpStatus.UNAUTHORIZED, Map.of("code", "unauthorized",
                    "message", "组织、用户名或密码错误，或账号未授权"));
        };
    }

    /** API calls get 401; page loads are redirected to the login page. */
    private AuthenticationEntryPoint entryPoint() {
        return (request, response, ex) -> {
            String uri = request.getRequestURI();
            if (uri.startsWith("/api/") || uri.startsWith("/mcp")) {
                writeJson(response, HttpStatus.UNAUTHORIZED, Map.of("code", "unauthorized", "message", "请先登录"));
            } else {
                response.sendRedirect("/login");
            }
        };
    }

    private static String clientIp(jakarta.servlet.http.HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).strip();
        }
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }

    private static java.util.List<String> roles(Authentication auth) {
        return auth.getAuthorities().stream().map(Object::toString)
                .map(a -> a.startsWith("ROLE_") ? a.substring(5) : a).toList();
    }

    private static void writeJson(HttpServletResponse response, HttpStatus status, Object body) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(mapper.writeValueAsString(body));
    }
}
