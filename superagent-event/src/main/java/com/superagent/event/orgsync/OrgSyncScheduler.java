package com.superagent.event.orgsync;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Every hour on the hour: syncs each company that chose an office suite and switched automatic sync on. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class OrgSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrgSyncScheduler.class);

    private final CompanyStore companies;
    private final OrgSyncService sync;

    OrgSyncScheduler(CompanyStore companies, OrgSyncService sync) {
        this.companies = companies;
        this.sync = sync;
    }

    @Scheduled(cron = "0 0 * * * *")
    public void runAll() {
        for (Company c : companies.list()) {
            if (!c.enabled()) {
                continue;
            }
            try {
                TenantContext.run(c.id(), () -> {
                    if (sync.scheduled()) {
                        sync.sync();
                    }
                });
            } catch (RuntimeException e) {
                log.warn("scheduled directory sync skipped for {}: {}", c.id(), e.toString());
            }
        }
    }
}
