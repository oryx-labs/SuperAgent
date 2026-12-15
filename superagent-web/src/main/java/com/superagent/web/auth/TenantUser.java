package com.superagent.web.auth;

import com.superagent.platform.tenant.CompanyService;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;

import java.util.Collection;
import java.util.List;

/**
 * A signed-in person: the principal's name is their user id (what everything they own records), and the company
 * they signed in to is carried along, so each request runs as it without looking it up.
 */
public class TenantUser extends User {

    private final String companyId;
    private final String loginName;

    TenantUser(String userId, String companyId, String loginName, String passwordHash, boolean enabled,
               Collection<? extends GrantedAuthority> authorities) {
        super(userId, passwordHash, enabled, true, true, true, authorities);
        this.companyId = companyId;
        this.loginName = loginName;
    }

    /**
     * {@code user} signed in to {@code companyId}. Every way of signing in (password, phone, SSO, a second factor)
     * makes its principal here, so they all grant the same.
     */
    static TenantUser of(com.superagent.core.user.User user, String companyId, CompanyService companies) {
        return new TenantUser(user.id(), companyId, user.username(), user.passwordHash() == null ? "" : user.passwordHash(),
                user.enabled(), authoritiesOf(user, companyId, companies));
    }

    /** What signing in grants {@code user} of {@code companyId}: their roles, and admin as well for the company's owner. */
    static List<GrantedAuthority> authoritiesOf(com.superagent.core.user.User user, String companyId, CompanyService companies) {
        return AuthorityUtils.createAuthorityList(
                AppUserDetailsService.authorities(user.roles(), companies.isOwner(companyId, user.id())));
    }

    public String companyId() {
        return companyId;
    }

    /** The name they typed to sign in (their username in the company). */
    public String loginName() {
        return loginName;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TenantUser t && super.equals(o) && companyId.equals(t.companyId);
    }

    @Override
    public int hashCode() {
        return super.hashCode() * 31 + companyId.hashCode();
    }
}
