package com.superagent.event.channel;

import com.superagent.core.channel.ChannelHealth;
import com.superagent.core.notice.NoticeEvents;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.integration.IntegrationService;
import com.superagent.platform.tenant.CompanyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Watches channel health and tells a company's administrators when a connection has failed and stayed down. One
 * notice per channel per six hours, so a flapping connection doesn't fill the to-do page; a recovery resets the clock.
 */
@Service
public class ChannelAlertService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ChannelAlertService.class);
    private static final Duration REPEAT = Duration.ofHours(6);

    private final ChannelHealthService health;
    private final IntegrationService integrations;
    private final CompanyService companies;
    private final ApplicationEventPublisher events;
    private final Map<String, Instant> alerted = new ConcurrentHashMap<>();
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "channel-alerts");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean running;

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    public ChannelAlertService(ChannelHealthService health, IntegrationService integrations,
                               CompanyService companies, ApplicationEventPublisher events) {
        this.health = health;
        this.integrations = integrations;
        this.companies = companies;
        this.events = events;
    }

    void check() {
        for (ChannelHealth channel : health.all()) {
            String key = key(channel.channel());
            if (!"error".equals(channel.status())) {
                alerted.remove(key); // recovered (or not failing): the next failure may alert at once
                continue;
            }
            Instant last = alerted.get(key);
            if (last != null && last.plus(REPEAT).isAfter(Instant.now())) {
                continue;
            }
            alerted.put(key, Instant.now());
            if (integrations.ready(channel.channel())) {
                events.publishEvent(new NoticeEvents.ChannelUnhealthy(channel.channel(), channel.lastError()));
            }
        }
    }

    @Override
    public void start() {
        running = true;
        ticker.scheduleWithFixedDelay(() -> com.superagent.cluster.ClusterJobs.run(cluster, "job:channel-alerts", Duration.ofMinutes(12),
                () -> companies.forEach(() -> {
            try {
                check();
            } catch (RuntimeException e) {
                log.warn("channel alert check failed: {}", e.getMessage());
            }
        })), 1, 5, TimeUnit.MINUTES);
    }

    @Override
    public void stop() {
        running = false;
        ticker.shutdownNow();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private static String key(String channel) {
        return TenantContext.current().orElse("") + "/" + channel;
    }
}
