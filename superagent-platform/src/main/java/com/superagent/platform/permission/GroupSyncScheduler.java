package com.superagent.platform.permission;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.permission.ExternalGroupSync;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Duration;

/**
 * Every minute, each company's directory sources (SCIM / LDAP) that are due are synced
 * (docs/superagent-permission.html §4.2). One node runs it (a cluster job when there is a cluster).
 */
@Configuration(proxyBeanMethods = false)
public class GroupSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(GroupSyncScheduler.class);

    private final CompanyStore companies;
    private final ExternalGroupSync sync;
    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    public GroupSyncScheduler(CompanyStore companies, ExternalGroupSync sync) {
        this.companies = companies;
        this.sync = sync;
    }

    @Scheduled(fixedDelayString = "${superagent.permission.group-sync-ms:60000}", initialDelay = 60_000)
    public void tick() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:permission-group-sync", Duration.ofMinutes(10),
                this::runOnce);
    }

    private void runOnce() {
        for (Company c : companies.list()) {
            if (!c.enabled()) {
                continue;
            }
            try {
                TenantContext.run(c.id(), sync::syncDue);
            } catch (RuntimeException e) {
                log.warn("directory group sync skipped for {}: {}", c.id(), e.toString());
            }
        }
    }
}
