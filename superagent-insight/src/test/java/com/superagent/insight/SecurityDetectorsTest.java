package com.superagent.insight;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** D-7: the security rules are notification detectors; the same finding is one alert, resolved when it clears. */
class SecurityDetectorsTest {

    private final SecurityRules rules = mock(SecurityRules.class);
    private final List<NotificationMessage> published = new ArrayList<>();
    private final List<String> resolved = new ArrayList<>();
    private final NotificationPublisher publisher = new NotificationPublisher() {
        @Override
        public void publish(NotificationMessage message) {
            published.add(message);
        }

        @Override
        public void resolve(String fingerprint, String body) {
            resolved.add(fingerprint);
        }
    };
    private final NotificationStore store = mock(NotificationStore.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final CompanyStore companies = mock(CompanyStore.class);
    private final SecurityDetectors detectors = new SecurityDetectors(rules, publisher, store, settings, companies);

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void publishesEachFindingAndResolvesTheOnesThatCleared() {
        when(settings.reportingZone(null)).thenReturn(ZoneOffset.UTC);
        when(companies.list()).thenReturn(List.of(new Company("acme", "Acme", true, null, null, null, null, null, null)));
        when(store.detector(any())).thenReturn(Optional.empty());
        Instant now = Instant.now();
        when(rules.findings(any(), any(), any(), any())).thenReturn(List.of(
                new SecurityRules.Finding(SecurityRules.EGRESS, "high", "“助手” 2 次访问未放行的地址被拦",
                        "出网拦截", "ag1", "ada", "security-actions?system=egress&agent=ag1", now,
                        "security:egress:ag1")));
        Notification stale = new Notification("n1", NotificationKind.ALERT, "security", NotificationSeverity.MAJOR,
                "旧告警", "旧", null, Map.of(), "security:isolation", NotificationStatus.FIRING, null, true, 1, now,
                now, null);
        when(store.listNotifications(eq(NotificationKind.ALERT), isNull(), eq("security"),
                eq(NotificationStatus.FIRING), anyInt())).thenReturn(List.of(stale));

        detectors.tick();

        assertThat(published).hasSize(1);
        NotificationMessage m = published.get(0);
        assertThat(m.fingerprint()).isEqualTo("security:egress:ag1");
        assertThat(m.severity()).isEqualTo(NotificationSeverity.CRITICAL);
        assertThat(m.link()).isEqualTo("security-actions?system=egress&agent=ag1");
        assertThat(m.labels()).containsEntry("rule", "egress");
        // the one that cleared is resolved
        assertThat(resolved).containsExactly("security:isolation");
    }

    @Test
    void aDisabledRuleIsNotPublished() {
        when(settings.reportingZone(null)).thenReturn(ZoneOffset.UTC);
        when(companies.list()).thenReturn(List.of(new Company("acme", "Acme", true, null, null, null, null, null, null)));
        when(store.detector(any())).thenReturn(Optional.empty());
        when(store.detector("security_egress")).thenReturn(Optional.of(
                new NotificationDetector("security_egress", false, "{}", 60, null, null)));
        when(rules.findings(any(), any(), any(), any())).thenReturn(List.of(
                new SecurityRules.Finding(SecurityRules.EGRESS, "high", "t", "d", "ag1", "ada", "x", Instant.now(),
                        "security:egress:ag1")));
        when(store.listNotifications(any(), any(), any(), any(), anyInt())).thenReturn(List.of());

        detectors.tick();

        assertThat(published).isEmpty();
    }
}
