package com.superagent.platform.tenant;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStarted;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The companies using this system, and which one a person or a piece of background work belongs to.
 *
 * <p>A company's id is its organization's short name, typed at sign-in next to the username (usernames are only
 * unique within a company). There is no built-in one: every organization is registered (see OrganizationService), and
 * all are equal. Each treats the runtime as its own: today they share one machine, later each gets its own.
 */
@Service
public class CompanyService {

    private static final Logger log = LoggerFactory.getLogger(CompanyService.class);

    private final CompanyStore companies;
    private final ApplicationEventPublisher events;
    private final AtomicInteger turn = new AtomicInteger();

    public CompanyService(CompanyStore companies, ApplicationEventPublisher events) {
        this.companies = companies;
        this.events = events;
    }

    /** Start-up work on company data runs once per company, as that company (see {@link CompanyStarted}). */
    @EventListener(ApplicationReadyEvent.class)
    void startCompanies() {
        for (String id : enabledIds()) {
            TenantContext.run(id, () -> events.publishEvent(new CompanyStarted(id)));
        }
    }

    /** The enabled company with this organization short name. */
    public Optional<String> enabledCompany(String org) {
        return org == null || org.isBlank() ? Optional.empty()
                : companies.find(org.strip().toLowerCase(java.util.Locale.ROOT)).filter(Company::enabled).map(Company::id);
    }

    public boolean exists(String id) {
        return companies.find(id).isPresent();
    }

    /** Saves a new company and runs its start-up work (seeded connectors and skills, its IM connections). */
    public Company create(String id, String name) {
        return create(id, name, null);
    }

    /** A new company whose owner is {@code ownerUserId} (the account registration creates). */
    public Company create(String id, String name, String ownerUserId) {
        java.time.Instant now = java.time.Instant.now();
        Company c = companies.save(new Company(id, name, true, null, null, null, null, ownerUserId, now, now));
        TenantContext.run(id, () -> events.publishEvent(new CompanyStarted(id)));
        log.info("company {} ({}) created, owner {}", id, name, ownerUserId);
        return c;
    }

    /** The company's owner (super administrator), or null when one was never recorded. */
    public String ownerOf(String companyId) {
        return companies.find(companyId).map(Company::ownerUserId).orElse(null);
    }

    /** Whether {@code userId} is this company's owner. */
    public boolean isOwner(String companyId, String userId) {
        return userId != null && userId.equals(ownerOf(companyId));
    }

    /** Records an owner for a company that has none (companies created before owners existed); never replaces one. */
    public void assignOwnerIfAbsent(String companyId, String userId) {
        companies.find(companyId).filter(c -> c.ownerUserId() == null)
                .ifPresent(c -> companies.save(c.withOwner(userId)));
    }

    /** Makes {@code userId} the owner, replacing whoever held it; callers do the access check and confirmation. */
    public Company setOwner(String companyId, String userId) {
        Company c = companies.find(companyId).orElseThrow(() -> new IllegalStateException("No such company: " + companyId));
        return companies.save(c.withOwner(userId));
    }

    public List<String> enabledIds() {
        return companies.list().stream().filter(Company::enabled).map(Company::id).toList();
    }

    /**
     * Runs {@code work} once per enabled company, as that company. For background loops: one company's failure
     * is logged here and doesn't stop the others' turn — this is the loop's central error point.
     */
    public void forEach(Runnable work) {
        List<String> ids = enabledIds();
        // Round-robin the starting company, so no company is always served first when work is scarce.
        int start = ids.isEmpty() ? 0 : Math.floorMod(turn.getAndIncrement(), ids.size());
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get((start + i) % ids.size());
            try {
                TenantContext.run(id, work);
            } catch (RuntimeException e) {
                log.warn("Background work failed for company {}", id, e);
            }
        }
    }
}
