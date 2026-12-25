package com.superagent.insight;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationDetector;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.notify.NotificationStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.settings.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The security detection rules as notification detectors (docs/superagent-agent-security.html §6.1): every minute,
 * per company, {@link SecurityRules} is evaluated over today so far and each finding is published as an alert;
 * alerts whose condition has gone are resolved. The alert store's fingerprint dedup makes the same rule on the same
 * object one alert while it fires, so it is pushed once (and only repeated if a route's repeat window says so).
 */
@Component
public class SecurityDetectors {

    private static final Logger log = LoggerFactory.getLogger(SecurityDetectors.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String SOURCE = "security";

    private final SecurityRules rules;
    private final NotificationPublisher publisher;
    private final NotificationStore store;
    private final SettingsService settings;
    private final CompanyStore companies;

    public SecurityDetectors(SecurityRules rules, NotificationPublisher publisher, NotificationStore store,
                             SettingsService settings, CompanyStore companies) {
        this.rules = rules;
        this.publisher = publisher;
        this.store = store;
        this.settings = settings;
        this.companies = companies;
    }

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(fixedDelayString = "${superagent.insight.security-detector-ms:60000}")
    public void tick() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:security-detectors", Duration.ofMinutes(5),
                this::tickOnce);
    }

    private void tickOnce() {
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::run);
            } catch (RuntimeException e) {
                log.warn("security detectors for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }

    void run() {
        ZoneId zone = settings == null ? ZoneId.systemDefault() : settings.reportingZone(null);
        Instant now = Instant.now();
        Instant from = LocalDate.now(zone).atStartOfDay(zone).toInstant();
        List<SecurityRules.Finding> findings = rules.findings(from, now, zone, thresholds());
        Set<String> seen = new HashSet<>();
        for (SecurityRules.Finding f : findings) {
            if (!enabled(f.rule())) {
                continue;
            }
            seen.add(f.fingerprint());
            publisher.publish(NotificationMessage.alert(SOURCE, severity(f.severity()), f.title(),
                            f.detail() + "。到「安全分析」查看。", f.fingerprint())
                    .withLink(f.target())
                    .withLabel("rule", f.rule()));
        }
        for (Notification n : store.listNotifications(NotificationKind.ALERT, null, SOURCE,
                NotificationStatus.FIRING, 200)) {
            String fp = n.fingerprint();
            if (fp != null && !seen.contains(fp) && enabled(ruleOf(fp))) {
                publisher.resolve(fp, "情况已恢复。");
            }
        }
    }

    private SecurityRules.Thresholds thresholds() {
        SecurityRules.Thresholds d = SecurityRules.Thresholds.defaults();
        return new SecurityRules.Thresholds(
                threshold("security_permission", "denyCount", d.permissionDenyCount()),
                threshold("security_write_spike", "factor", d.writeSpikeFactor()),
                threshold("security_off_hours", "writes", d.offHoursWrites()),
                threshold("security_off_hours", "start", d.offHoursStart()),
                threshold("security_off_hours", "end", d.offHoursEnd()),
                settings == null ? d.spendFactor() : settings.spendAnomalyFactor(),
                settings == null ? d.spendMinUsd() : settings.spendAnomalyMinUsd());
    }

    private boolean enabled(String rule) {
        String key = keyOf(rule);
        return store.detector(key).map(NotificationDetector::enabled).orElse(true);
    }

    private int threshold(String key, String field, int fallback) {
        String json = store.detector(key).map(NotificationDetector::thresholdJson).orElse(null);
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            JsonNode node = JSON.readTree(json);
            return node.has(field) ? node.get(field).asInt(fallback) : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String keyOf(String rule) {
        return "security_" + rule;
    }

    private static String ruleOf(String fingerprint) {
        String rest = fingerprint.startsWith("security:") ? fingerprint.substring("security:".length()) : fingerprint;
        int i = rest.indexOf(':');
        return i < 0 ? rest : rest.substring(0, i);
    }

    private static NotificationSeverity severity(String severity) {
        return switch (severity) {
            case "high" -> NotificationSeverity.CRITICAL;
            case "medium" -> NotificationSeverity.MAJOR;
            default -> NotificationSeverity.MINOR;
        };
    }
}
