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

/** Runs {@link UserItemAdvancer} for every company every {@code tick-seconds} (default 20s). */
@Component
class UserItemAdvancementLoop {

    private static final Logger log = LoggerFactory.getLogger(UserItemAdvancementLoop.class);

    private final CompanyService companies;
    private final UserItemAdvancer advancer;
    private final boolean enabled;
    private final long tickSeconds;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "user-item-advancement");
        t.setDaemon(true);
        return t;
    });

    UserItemAdvancementLoop(CompanyService companies, UserItemAdvancer advancer,
                            @Value("${superagent.advancement.enabled:true}") boolean enabled,
                            @Value("${superagent.advancement.tick-seconds:20}") long tickSeconds) {
        this.companies = companies;
        this.advancer = advancer;
        this.enabled = enabled;
        this.tickSeconds = Math.max(5, tickSeconds);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!enabled) {
            log.info("work item advancement disabled");
            return;
        }
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                companies.forEach(() -> advancer.tick(Instant.now()));
            } catch (RuntimeException e) {
                log.warn("work item advancement pass failed (will retry): {}", e.getMessage(), e); // keep the schedule alive
            }
        }, tickSeconds, tickSeconds, TimeUnit.SECONDS);
        log.info("work item advancement started (every {}s)", tickSeconds);
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
    }
}
