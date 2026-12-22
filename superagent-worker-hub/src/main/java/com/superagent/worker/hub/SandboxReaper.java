package com.superagent.worker.hub;

import com.superagent.cluster.ClusterJobService;
import com.superagent.cluster.ClusterJobs;
import com.superagent.core.sandbox.Sandbox;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Persistent sandboxes' recycling (docs/superagent-runtime-isolation.html §16): a running sandbox idle for the
 * company's idle-stop minutes is stopped (its volumes kept), and when the company turned on auto-destroy, one unused
 * for its days is removed with its data. One router does it per round (cluster lease).
 */
@Component
public class SandboxReaper {

    private static final Logger log = LoggerFactory.getLogger(SandboxReaper.class);

    private final SandboxService sandboxes;
    private final SandboxSettings settings;
    private final CompanyStore companies;
    private ClusterJobService cluster; // null in tests: runs on this node

    public SandboxReaper(SandboxService sandboxes, SandboxSettings settings, CompanyStore companies) {
        this.sandboxes = sandboxes;
        this.settings = settings;
        this.companies = companies;
    }

    @Autowired(required = false)
    void setCluster(ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void sweep() {
        ClusterJobs.run(cluster, "job:sandbox-reaper", this::sweepAll);
    }

    private void sweepAll() {
        for (var company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::sweepCompany);
            } catch (RuntimeException e) {
                log.warn("company {}: persistent sandbox sweep failed: {}", company.id(), e.getMessage());
            }
        }
    }

    /** Stops idle running sandboxes and removes ones past the company's auto-destroy days. */
    void sweepCompany() {
        Instant now = Instant.now();
        int idleMinutes = settings.idleStopMinutes();
        boolean destroy = settings.autoDestroy();
        Duration destroyAfter = Duration.ofDays(Math.max(1, settings.destroyAfterDays()));
        sandboxes.sweepRemoving();
        for (Sandbox s : sandboxes.list()) {
            if (s.removing()) {
                continue;
            }
            try {
                if (destroy && s.lastUsedAt() != null && s.lastUsedAt().isBefore(now.minus(destroyAfter))) {
                    sandboxes.remove(s.id());
                    log.info("sandbox {} removed: unused for {} days", s.id(), settings.destroyAfterDays());
                } else if (idleMinutes > 0 && Sandbox.STATUS_RUNNING.equals(s.status()) && s.lastUsedAt() != null
                        && s.lastUsedAt().isBefore(now.minus(Duration.ofMinutes(idleMinutes)))) {
                    sandboxes.stop(s.id());
                    log.info("sandbox {} stopped: idle for {} minutes", s.id(), idleMinutes);
                }
            } catch (Exception e) {
                log.debug("sandbox {} not swept now: {}", s.id(), e.toString()); // its Worker is offline: next round
            }
        }
    }
}
