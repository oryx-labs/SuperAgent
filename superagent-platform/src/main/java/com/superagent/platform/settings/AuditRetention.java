package com.superagent.platform.settings;

import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Retention for the audit trail: once a day, each company's events older than its {@code audit.retentionDays} setting
 * are dropped. 0 (the default) keeps them all. The trail stays append-only through the API — this is the one
 * operator-level deletion, and it never touches anything newer than the cutoff.
 */
@Component
public class AuditRetention {

    static final String SETTING = "audit.retentionDays";
    private static final Logger log = LoggerFactory.getLogger(AuditRetention.class);

    private final CompanyStore companies;
    private final SystemSettingStore settings;
    private final AuditService audit;

    public AuditRetention(CompanyStore companies, SystemSettingStore settings, AuditService audit) {
        this.companies = companies;
        this.settings = settings;
        this.audit = audit;
    }


    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(cron = "0 30 3 * * *")
    void prune() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:audit-retention", java.time.Duration.ofMinutes(30),
                this::pruneOnce);
    }

    private void pruneOnce() {
        Instant now = Instant.now();
        for (Company company : companies.list()) {
            if (!company.enabled()) {
                continue;
            }
            try {
                TenantContext.run(company.id(), () -> {
                    int days = days(settings.all().get(SETTING));
                    if (days <= 0) {
                        return;
                    }
                    int removed = audit.pruneBefore(now.minus(Duration.ofDays(days)));
                    if (removed > 0) {
                        log.info("audit: pruned {} events older than {} days for {}", removed, days, company.id());
                    }
                });
            } catch (RuntimeException e) {
                log.warn("audit retention failed for {}: {}", company.id(), e.toString());
            }
        }
    }

    private static int days(String raw) {
        try {
            return raw == null || raw.isBlank() ? 0 : Math.max(0, Integer.parseInt(raw.strip()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
