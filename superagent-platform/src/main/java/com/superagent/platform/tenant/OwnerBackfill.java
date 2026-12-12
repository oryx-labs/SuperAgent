package com.superagent.platform.tenant;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStarted;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Comparator;

/**
 * Companies made before owners existed get one once, on the first start: their earliest administrator. New companies
 * get their owner at registration. This only fills a gap — an owner already recorded is never replaced.
 */
@Component
public class OwnerBackfill {

    private static final Logger log = LoggerFactory.getLogger(OwnerBackfill.class);

    private final CompanyStore companies;
    private final UserStore users;

    public OwnerBackfill(CompanyStore companies, UserStore users) {
        this.companies = companies;
        this.users = users;
    }

    @EventListener
    void on(CompanyStarted event) {
        TenantContext.run(event.companyId(), () -> {
            Company company = companies.find(event.companyId()).orElse(null);
            if (company == null || company.ownerUserId() != null) {
                return;
            }
            users.listUsers().stream()
                    .filter(User::isAdmin)
                    .min(Comparator.comparing(User::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(User::id))
                    .ifPresent(owner -> {
                        companies.save(company.withOwner(owner.id()));
                        log.info("company {}: owner set to its earliest administrator {}", event.companyId(), owner.id());
                    });
        });
    }
}
