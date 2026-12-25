package com.superagent.insight;

import com.superagent.core.companymcp.CompanyMcpCallStore;
import com.superagent.core.security.AgentActionStore;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.settings.SettingsService;
import com.superagent.platform.tenant.CompanyService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Daily retention for security records: audit events, agent actions and company MCP calls older than the company's
 * "security records kept" setting (default 180 days) are deleted, per company in its own tenant. The agent run log
 * follows the same setting in its own pruner (it also keeps each agent's newest 5000 lines).
 */
@Component
public class SecurityRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(SecurityRetentionJob.class);

    private final CompanyService companies;
    private final SettingsService settings;
    private final AuditService audit;
    private final AgentActionStore actions;
    private final CompanyMcpCallStore calls;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "security-retention");
        t.setDaemon(true);
        return t;
    });

    public SecurityRetentionJob(CompanyService companies, SettingsService settings, AuditService audit,
                                AgentActionStore actions, CompanyMcpCallStore calls) {
        this.companies = companies;
        this.settings = settings;
        this.audit = audit;
        this.actions = actions;
        this.calls = calls;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        timer.scheduleWithFixedDelay(() -> companies.forEach(this::prune), 5, 24 * 60, TimeUnit.MINUTES);
    }

    /** Deletes records older than the retained days for the current company; returns how many of each went. */
    int[] prune() {
        int days = settings == null ? SettingsService.DEFAULT_SECURITY_RETENTION_DAYS : settings.securityRetentionDays();
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        int auditRows = audit == null ? 0 : audit.pruneBefore(cutoff);
        int actionRows = actions == null ? 0 : actions.deleteBefore(cutoff);
        int callRows = calls == null ? 0 : calls.deleteBefore(cutoff);
        if (auditRows + actionRows + callRows > 0) {
            log.info("security retention ({} days): pruned {} audit events, {} agent actions, {} company MCP calls",
                    days, auditRows, actionRows, callRows);
        }
        return new int[]{auditRows, actionRows, callRows};
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
    }
}
