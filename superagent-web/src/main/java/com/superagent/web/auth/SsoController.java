package com.superagent.web.auth;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.sso.SsoProviderDto;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.IdentityNotLinkedException;
import com.superagent.core.user.User;
import com.superagent.platform.mfa.MfaService;
import com.superagent.platform.settings.LoginSettingsService;
import com.superagent.platform.settings.SettingsService;
import com.superagent.platform.sso.SsoService;
import com.superagent.platform.tenant.CompanyService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Signing in through the company's identity provider. The sign-in page names the organization; this hands the browser
 * to the provider and, when it comes back, makes the same session a password sign-in would. An identity nobody bound
 * to an employee is refused — never auto-created, never matched by phone or email.
 */
@RestController
@RequestMapping(ApiPaths.AUTH_SSO)
public class SsoController {

    private static final Logger log = LoggerFactory.getLogger(SsoController.class);

    private final SsoService sso;
    private final CompanyService companies;
    private final SettingsService settings;
    private final SessionRegistry sessionRegistry;
    private final SessionDirectory sessions;
    private final MfaService mfa;
    private final MfaChallenges mfaChallenges;
    private final LoginSettingsService loginSettings;
    private final SecurityContextRepository contextRepository = new HttpSessionSecurityContextRepository();

    public SsoController(SsoService sso, CompanyService companies, SettingsService settings,
                         SessionRegistry sessionRegistry, SessionDirectory sessions, MfaService mfa,
                         MfaChallenges mfaChallenges, LoginSettingsService loginSettings) {
        this.sso = sso;
        this.companies = companies;
        this.settings = settings;
        this.sessionRegistry = sessionRegistry;
        this.sessions = sessions;
        this.mfa = mfa;
        this.mfaChallenges = mfaChallenges;
        this.loginSettings = loginSettings;
    }

    /** What the sign-in page shows for one organization. */
    @GetMapping("/providers")
    public ApiResponse<List<SsoProviderDto>> providers(@RequestParam(required = false) String org) {
        String id = org == null ? "" : org.strip().toLowerCase(Locale.ROOT);
        return companies.enabledCompany(id)
                .map(c -> ApiResponse.ok(sso.providers(c)))
                .orElseGet(() -> ApiResponse.ok(List.of()));
    }

    @GetMapping("/{provider}/start")
    public void start(@PathVariable String provider, @RequestParam(required = false) String org,
                      HttpServletRequest request, HttpServletResponse response) throws IOException {
        String id = org == null ? "" : org.strip().toLowerCase(Locale.ROOT);
        var company = companies.enabledCompany(id);
        if (company.isEmpty()) {
            response.sendRedirect("/login?sso=failed");
            return;
        }
        // The provider only accepts the registered redirect URI: it must be the company's canonical public address.
        String base = settings.publicUrl();
        if (base == null || base.isBlank()) {
            response.sendRedirect("/login?sso=nopublic");
            return;
        }
        String redirectUri = (base.endsWith("/") ? base.substring(0, base.length() - 1) : base)
                + ApiPaths.AUTH_SSO + "/" + provider + "/callback";
        try {
            response.sendRedirect(sso.start(company.get(), provider, redirectUri));
        } catch (RuntimeException e) {
            log.warn("sso start ({}) failed for {}: {}", provider, company.get(), e.toString());
            response.sendRedirect("/login?sso=failed");
        }
    }

    @GetMapping("/{provider}/callback")
    public void callback(@PathVariable String provider, @RequestParam(required = false) String code,
                         @RequestParam(required = false) String state,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        SsoService.SignedIn signed;
        try {
            signed = sso.callback(provider, state, code);
        } catch (IdentityNotLinkedException e) {
            log.info("sso callback ({}) from an unbound identity: {}", provider, e.getMessage());
            response.sendRedirect("/login?sso=unlinked");
            return;
        } catch (ForbiddenException e) {
            response.sendRedirect("/login?sso=disabled");
            return;
        } catch (RuntimeException e) {
            log.warn("sso callback ({}) failed: {}", provider, e.toString());
            response.sendRedirect("/login?sso=failed");
            return;
        }
        boolean hasMfa = TenantContext.call(signed.companyId(), () -> mfa.enabled(signed.user().id()));
        boolean mfaForced = TenantContext.call(signed.companyId(), loginSettings::mfaForced);
        if (hasMfa || mfaForced) {
            // The provider proved who it is; the second factor (or setting one up) happens on the sign-in page. The
            // session carrying the pending challenge is rotated first, so a pre-set ID cannot ride it into the
            // authenticated session.
            HttpSession session = request.getSession(true);
            request.changeSessionId();
            mfaChallenges.start(session, signed.companyId(), signed.user().id(), signed.user().username(),
                    "sso-" + provider, hasMfa ? MfaChallenges.VERIFY : MfaChallenges.ENROLL);
            response.sendRedirect(hasMfa ? "/login?mfa=verify" : "/login?mfa=enroll");
            return;
        }
        signIn(request, response, signed.companyId(), signed.user(), provider);
    }

    /** The session is the same one a password sign-in makes: same principal, same device entry, same audit. */
    private void signIn(HttpServletRequest request, HttpServletResponse response, String companyId, User user,
                        String provider) throws IOException {
        boolean owner = companies.isOwner(companyId, user.id());
        List<GrantedAuthority> authorities = AuthorityUtils.createAuthorityList(
                AppUserDetailsService.authorities(user.roles(), owner));
        TenantUser principal = new TenantUser(user.id(), companyId, user.username(),
                user.passwordHash() == null ? "" : user.passwordHash(), user.enabled(), authorities);
        UsernamePasswordAuthenticationToken auth =
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        HttpSession session = request.getSession(true);
        String previousId = session.getId();
        String sessionId = request.changeSessionId(); // rotate before the ID becomes an authenticated session
        sessionRegistry.removeSessionInformation(previousId);
        session.setAttribute(AuthController.SESSION_LOGIN_METHOD, "sso-" + provider);
        sessionRegistry.registerNewSession(sessionId, principal);
        sessions.record(sessionId, user.id(), companyId, SessionDirectory.deviceOf(
                request.getHeader("User-Agent")), clientIp(request));
        contextRepository.saveContext(context, request, response);
        response.sendRedirect("/");
    }

    private static String headerOr(HttpServletRequest request, String name, String fallback) {
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).strip();
        }
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }
}
