package com.superagent.observability;

import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Daily, per company: detail and rollups each kept as long as that company chose. */
@Component
public class ObsRetention {

    private static final Logger log = LoggerFactory.getLogger(ObsRetention.class);

    private final ObservabilityStore store;
    private final CompanyStore companies;
    private final ObsProperties props;
    private final ObsSettingsService settings;

    public ObsRetention(ObservabilityStore store, CompanyStore companies, ObsProperties props,
                        ObsSettingsService settings) {
        this.store = store;
        this.companies = companies;
        this.props = props;
        this.settings = settings;
    }


    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(cron = "${superagent.observability.retention-cron:0 40 3 * * *}")
    public void tick() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:obs-retention", java.time.Duration.ofMinutes(30),
                this::tickOnce);
    }

    private void tickOnce() {
        if (!props.isEnabled()) {
            return;
        }
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::clean);
            } catch (RuntimeException e) {
                log.warn("observability retention for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }

    void clean() {
        ObsCompanySettings s = settings.current();
        Instant now = Instant.now();
        int traces = store.deleteDetailBefore(now.minus(Duration.ofDays(s.detailRetentionDays())));
        int rollups = store.deleteRollupsBefore(now.minus(Duration.ofDays(s.rollupRetentionDays())));
        if (traces > 0 || rollups > 0) {
            log.info("observability retention for company {}: {} traces, {} rollup rows removed",
                    TenantContext.require(), traces, rollups);
        }
    }
}
