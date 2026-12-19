package com.superagent.orchestrator.advance;

import com.superagent.platform.tenant.CompanyService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Runs {@link RequirementPlanner} for every company every {@code tick-seconds} (default 20s). */
@Component
class RequirementPlanningLoop {

    private static final Logger log = LoggerFactory.getLogger(RequirementPlanningLoop.class);

    private final CompanyService companies;
    private final RequirementPlanner planner;

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    private final boolean enabled;
    private final long tickSeconds;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "requirement-planning");
        t.setDaemon(true);
        return t;
    });

    RequirementPlanningLoop(CompanyService companies, RequirementPlanner planner,
                            @Value("${superagent.advancement.enabled:true}") boolean enabled,
                            @Value("${superagent.advancement.tick-seconds:20}") long tickSeconds) {
        this.companies = companies;
        this.planner = planner;
        this.enabled = enabled;
        this.tickSeconds = Math.max(5, tickSeconds);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!enabled) {
            log.info("requirement planning disabled");
            return;
        }
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                com.superagent.cluster.ClusterJobs.run(cluster, "job:requirement-planning",
                        java.time.Duration.ofMinutes(2), () -> companies.forEach(() -> planner.tick(Instant.now())));
            } catch (RuntimeException e) {
                log.warn("requirement planning pass failed (will retry): {}", e.getMessage(), e);
            }
        }, tickSeconds, tickSeconds, TimeUnit.SECONDS);
        log.info("requirement planning started (every {}s)", tickSeconds);
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
    }
}
