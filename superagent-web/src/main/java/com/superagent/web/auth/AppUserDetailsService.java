package com.superagent.web.auth;

import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.core.verification.LoginPolicy;
import com.superagent.platform.tenant.CompanyService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Resolves a sign-in: the organization and the username in it (see {@link #KEY_SEPARATOR}), to that company's user.
 * Every account is a provisioned, enabled LOCAL user in the {@link UserStore}; there is no configured one.
 */
@Service
public class AppUserDetailsService implements UserDetailsService {

    /** Joins the organization and the username into the one name Spring's form login passes along. */
    static final char KEY_SEPARATOR = '\n';

    private final UserStore users;
    private final CompanyService companies;
    private final ObjectProvider<LoginPolicy> loginPolicy;
    private LoginAttempts attempts; // null in tests: no lock-out

    @Autowired(required = false)
    void setAttempts(LoginAttempts attempts) {
        this.attempts = attempts;
    }

    public AppUserDetailsService(UserStore users, CompanyService companies) {
        this(users, companies, null);
    }

    @Autowired
    public AppUserDetailsService(UserStore users, CompanyService companies, ObjectProvider<LoginPolicy> loginPolicy) {
        this.users = users;
        this.companies = companies;
        this.loginPolicy = loginPolicy;
    }

    @Override
    public UserDetails loadUserByUsername(String key) {
        int at = key == null ? -1 : key.indexOf(KEY_SEPARATOR);
        if (at <= 0) {
            throw new UsernameNotFoundException("No organization given");
        }
        String org = key.substring(0, at).strip().toLowerCase(java.util.Locale.ROOT);
        String username = key.substring(at + 1).strip();
        String company = companies.enabledCompany(org)
                .orElseThrow(() -> new UsernameNotFoundException("No such organization: " + org));
        LoginPolicy policy = loginPolicy == null ? LoginPolicy.DEFAULTS : loginPolicy.getIfAvailable(() -> LoginPolicy.DEFAULTS);
        if (!Boolean.TRUE.equals(TenantContext.call(company, policy::passwordEnabled))) {
            throw new UsernameNotFoundException("Password login disabled for organization: " + org);
        }
        if (attempts != null && attempts.locked(company, username)) {
            throw new LockedException("Too many failed sign-ins");
        }
        User u = TenantContext.call(company, () -> users.findByUsername(username))
                .orElseThrow(() -> new UsernameNotFoundException("No such user: " + username));
        if (u.passwordHash() == null || u.passwordHash().isBlank()) {
            // non-local account (phone / SSO / WeChat): cannot sign in with a password
            throw new UsernameNotFoundException("User has no password login: " + username);
        }
        boolean owner = companies.isOwner(company, u.id());
        return new TenantUser(u.id(), company, u.username(), u.passwordHash(), u.enabled(),
                AuthorityUtils.createAuthorityList(authorities(u.roles(), owner)));
    }

    /** Maps bare role names to Spring authorities, always including ROLE_USER. */
    static String[] authorities(Set<String> roles) {
        return authorities(roles, false);
    }

    /**
     * The owners of a company are also its administrators ({@code ROLE_OWNER} and {@code ROLE_ADMIN}), whatever their
     * stored roles say: ownership is a company attribute, not a role that editing can grant or take away.
     */
    static String[] authorities(Set<String> roles, boolean owner) {
        Set<String> out = new LinkedHashSet<>();
        out.add("ROLE_USER");
        if (owner) {
            out.add("ROLE_ADMIN");
            out.add("ROLE_OWNER");
        }
        if (roles != null) {
            roles.forEach(r -> out.add(r.startsWith("ROLE_") ? r : "ROLE_" + r));
        }
        return out.toArray(String[]::new);
    }
}
