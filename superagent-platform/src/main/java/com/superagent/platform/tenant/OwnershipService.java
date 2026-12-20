package com.superagent.platform.tenant;

import com.superagent.core.error.ConflictException;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Ownership transfer: the one way a company's OWNER attribute changes hands. Only the current owner may start it;
 * the target must be an enabled member; both end up administrators (the previous owner keeps ADMIN).
 */
@Service
public class OwnershipService {

    private final CompanyStore companies;
    private final UserStore users;
    private com.superagent.core.audit.AuditRecorder audit; // null in tests: nothing to record

    public OwnershipService(CompanyStore companies, UserStore users) {
        this.companies = companies;
        this.users = users;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(com.superagent.core.audit.AuditRecorder audit) {
        this.audit = audit;
    }

    private org.springframework.context.ApplicationEventPublisher events; // null in tests: nobody told

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    /** What permission decisions know about someone changed ({@code userId} null: many people). */
    private void subjectChanged(String userId, String what) {
        if (events != null) {
            events.publishEvent(new com.superagent.core.permission.SubjectChanged(
                    com.superagent.core.tenant.TenantContext.require(), userId, what));
        }
    }

    /** Who owns the company, and whether {@code actor} is that person (only they see the transfer controls). */
    public com.superagent.api.org.OrgOwnerDto current(String actor) {
        Company company = companies.find(TenantContext.require())
                .orElseThrow(() -> new NotFoundException("Company not found"));
        String ownerId = company.ownerUserId();
        String name = ownerId == null ? null : users.findById(ownerId)
                .map(u -> u.displayName() == null || u.displayName().isBlank() ? u.username() : u.displayName())
                .orElse(null);
        return new com.superagent.api.org.OrgOwnerDto(ownerId, name, ownerId != null && ownerId.equals(actor));
    }

    public void transfer(String actor, String newOwnerUserId) {
        String companyId = TenantContext.require();
        Company company = companies.find(companyId).orElseThrow(() -> new NotFoundException("Company not found"));
        if (company.ownerUserId() == null || !company.ownerUserId().equals(actor)) {
            throw new ForbiddenException("只有公司所有者可以转让所有权");
        }
        if (newOwnerUserId == null || newOwnerUserId.isBlank()) {
            throw new IllegalArgumentException("请选择新的公司所有者");
        }
        User target = users.findById(newOwnerUserId)
                .orElseThrow(() -> new NotFoundException("User not found: " + newOwnerUserId));
        if (target.id().equals(actor)) {
            throw new ConflictException("这个人已经是公司所有者");
        }
        if (!target.enabled()) {
            throw new ConflictException("不能把所有权转让给已停用的账号");
        }
        User previous = users.findById(actor)
                .orElseThrow(() -> new NotFoundException("User not found: " + actor));
        users.save(withAdmin(target));
        users.save(withAdmin(previous));
        companies.save(company.withOwner(target.id()));
        subjectChanged(null, "owner");
        if (audit != null) {
            audit.record(actor, "owner.transfer", "user", target.id(), label(target), "from " + actor);
        }
    }

    private static String label(User user) {
        return user.displayName() == null || user.displayName().isBlank() ? user.username() : user.displayName();
    }

    private static User withAdmin(User user) {
        if (user.roles() != null && user.roles().contains("ADMIN")) {
            return user;
        }
        Set<String> roles = new LinkedHashSet<>(user.roles() == null ? Set.of() : user.roles());
        roles.add("ADMIN");
        return user.withRoles(roles);
    }
}
