package com.superagent.agent.chat;

import com.superagent.cluster.ClusterJobService;
import com.superagent.cluster.ClusterJobs;
import com.superagent.core.chat.LiveTurnStore;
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
 * Drops live turns that ended (or whose router stopped updating them) more than a while ago, and their events: a
 * reconnecting page can still replay a turn for a few minutes. One router does it per round (cluster lease).
 */
@Component
public class LiveTurnCleanup {

    private static final Logger log = LoggerFactory.getLogger(LiveTurnCleanup.class);
    /** How long a finished turn's events stay readable after it ends. */
    static final Duration KEEP = Duration.ofMinutes(10);

    private final LiveTurnStore store;
    private final CompanyStore companies;
    private ClusterJobService cluster; // null in tests: runs on this node

    public LiveTurnCleanup(LiveTurnStore store, CompanyStore companies) {
        this.store = store;
        this.companies = companies;
    }

    @Autowired(required = false)
    void setCluster(ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    public void sweep() {
        ClusterJobs.run(cluster, "job:live-turn-cleanup", this::sweepAll);
    }

    private void sweepAll() {
        Instant before = Instant.now().minus(KEEP);
        for (var company : companies.list()) {
            try {
                TenantContext.run(company.id(), () -> store.cleanup(before));
            } catch (RuntimeException e) {
                log.warn("company {}: could not clean up live turns: {}", company.id(), e.getMessage());
            }
        }
    }
}
