package com.superagent.notify;

import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What goes to Alertmanager: our labels, the ones it expects, and endsAt only once resolved. */
class AlertmanagerChannelTest {

    private static Notification notification(NotificationStatus status) {
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        return new Notification("n1", NotificationKind.ALERT, "alertmanager", NotificationSeverity.CRITICAL,
                "磁盘快满", "/data 95%", "https://runbook/1", Map.of("env", "prod", "alertname", "DiskFull"),
                "fp1", status, null, true, 2, now, now, status == NotificationStatus.RESOLVED ? now : null);
    }

    @Test
    void aFiringAlertCarriesItsLabelsAndNoEnd() {
        Map<String, Object> alert = AlertmanagerChannel.alert(notification(NotificationStatus.FIRING));

        assertThat(alert).doesNotContainKey("endsAt");
        assertThat(alert.get("startsAt")).isEqualTo("2026-12-16T10:00:00Z");
        assertThat(alert.get("generatorURL")).isEqualTo("https://runbook/1");
        @SuppressWarnings("unchecked")
        Map<String, String> labels = (Map<String, String>) alert.get("labels");
        assertThat(labels).containsEntry("alertname", "DiskFull").containsEntry("env", "prod")
                .containsEntry("severity", "critical").containsEntry("source", "alertmanager")
                .containsEntry("superagent_fingerprint", "fp1");
        @SuppressWarnings("unchecked")
        Map<String, String> annotations = (Map<String, String>) alert.get("annotations");
        assertThat(annotations).containsEntry("summary", "磁盘快满").containsEntry("description", "/data 95%");
    }

    @Test
    void aResolvedAlertCarriesItsEnd() {
        Map<String, Object> alert = AlertmanagerChannel.alert(notification(NotificationStatus.RESOLVED));
        assertThat(alert.get("endsAt")).isEqualTo("2026-12-16T10:00:00Z");
    }

    @Test
    void theEndpointIsFilledInFromBaseOrKeptWhole() {
        assertThat(AlertmanagerChannel.alertsUrl("https://am.example.com"))
                .isEqualTo("https://am.example.com/api/v2/alerts");
        assertThat(AlertmanagerChannel.alertsUrl("https://am.example.com/"))
                .isEqualTo("https://am.example.com/api/v2/alerts");
        assertThat(AlertmanagerChannel.alertsUrl("https://am.example.com/api/v2/alerts"))
                .isEqualTo("https://am.example.com/api/v2/alerts");
    }
}
