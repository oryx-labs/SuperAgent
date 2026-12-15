package com.superagent.storage.jdbc;

import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.DeliveryState;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationDelivery;
import com.superagent.core.notify.NotificationDetector;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationRoute;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationSilence;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Notifications and their delivery bookkeeping, through H2 in MySQL mode. */
@ExtendWith(InCompany.class)
class NotifyStoreTest {

    private static MysqlNotifyStore store() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:notify-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        return new MysqlNotifyStore(jdbc);
    }

    @Test
    void oneFingerprintKeepsOneFiringAlertWithItsCount() {
        MysqlNotifyStore store = store();
        Instant now = Instant.now();
        Notification first = notification("n1", "fp", NotificationStatus.FIRING, now);
        store.saveNotification(first);
        store.saveNotification(first.seenAgain(now.plusSeconds(30)));

        Notification read = store.findNotification("n1").orElseThrow();
        assertThat(read.count()).isEqualTo(2);
        assertThat(read.labels()).containsEntry("scope", "company");
        assertThat(store.findFiring("fp")).get().extracting(Notification::id).isEqualTo("n1");

        store.saveNotification(read.resolved(now.plusSeconds(60)));
        assertThat(store.findFiring("fp")).isEmpty();
        assertThat(store.listNotifications(NotificationKind.ALERT, NotificationSeverity.MAJOR, "quota",
                NotificationStatus.RESOLVED, 10)).hasSize(1);
    }

    @Test
    void deliveryIsUniquePerNotificationChannelAndTarget() {
        MysqlNotifyStore store = store();
        Instant now = Instant.now();
        store.saveNotification(notification("n1", "fp", NotificationStatus.FIRING, now));
        NotificationDelivery delivery = new NotificationDelivery("d1", "n1", "c1", "u1", DeliveryState.PENDING, 0,
                now, null, null, null, now);
        store.saveDelivery(delivery);
        store.saveDelivery(delivery.retrying("busy", now.plusSeconds(30)));

        assertThat(store.findDelivery("n1", "c1", "u1")).get().satisfies(d -> {
            assertThat(d.state()).isEqualTo(DeliveryState.PENDING);
            assertThat(d.attempts()).isEqualTo(1);
            assertThat(d.error()).isEqualTo("busy");
        });
        assertThat(store.dueDeliveries(now.plusSeconds(60), 10)).extracting(NotificationDelivery::id)
                .containsExactly("d1");
        assertThat(store.dueDeliveries(now, 10)).isEmpty();

        // One worker takes it; a second cannot, until the lease runs out.
        assertThat(store.claim("d1", now.plusSeconds(60), now.plusSeconds(120))).isTrue();
        assertThat(store.claim("d1", now.plusSeconds(60), now.plusSeconds(180))).isFalse();
        assertThat(store.dueDeliveries(now.plusSeconds(90), 10)).isEmpty();
        assertThat(store.dueDeliveries(now.plusSeconds(121), 10)).extracting(NotificationDelivery::id)
                .containsExactly("d1");
        assertThat(store.sentSince("c1", now.minusSeconds(60))).isZero();
    }

    @Test
    void channelsRoutesSilencesAndDetectorsRoundTripAndStayInTheirCompany() {
        MysqlNotifyStore store = store();
        Instant now = Instant.now();
        store.saveChannel(new ChannelInstance("c1", ChannelType.WEBHOOK, "运维", "https://example.com", true, "v2:x",
                NotificationSeverity.MINOR, 2, now, "boom", now));
        store.saveRoute(new NotificationRoute("r1", "只发运维", NotificationKind.ALERT, "worker",
                NotificationSeverity.MAJOR, Map.of("env", "prod"), true, List.of("c1", "c2"), 30, 5, now));
        store.saveSilence(new NotificationSilence("s1", "worker", Map.of(), now, now.plusSeconds(600), "升级", "ada",
                now));
        store.saveDetector(new NotificationDetector("worker_offline", true, "{\"minutes\":5}", 60, now, "0"));

        assertThat(store.channels()).extracting(ChannelInstance::id).containsExactly("c1");
        assertThat(store.routes()).extracting(NotificationRoute::channelIds).containsExactly(List.of("c1", "c2"));
        assertThat(store.routes().get(0).labels()).containsEntry("env", "prod");
        assertThat(store.routes().get(0).groupMinutes()).isEqualTo(5);
        assertThat(store.silences()).extracting(NotificationSilence::reason).containsExactly("升级");
        assertThat(store.detectors()).extracting(NotificationDetector::key).containsExactly("worker_offline");

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.channels()).isEmpty();
            assertThat(store.routes()).isEmpty();
            assertThat(store.silences()).isEmpty();
            assertThat(store.detectors()).isEmpty();
            assertThat(store.findNotification("n1")).isEmpty();
        });
    }

    @Test
    void notificationsOlderThanTheRetentionWindowGoWithTheirDeliveries() {
        MysqlNotifyStore store = store();
        Instant now = Instant.now();
        store.saveNotification(notification("old", "fp-old", NotificationStatus.RESOLVED, now.minusSeconds(200L * 86_400)));
        store.saveNotification(notification("fresh", "fp-fresh", NotificationStatus.FIRING, now));
        store.saveDelivery(new NotificationDelivery("d-old", "old", "c1", "", DeliveryState.SENT, 1, now, null, now,
                null, now));
        store.saveDelivery(new NotificationDelivery("d-fresh", "fresh", "c1", "", DeliveryState.PENDING, 0, now, null,
                null, null, now));

        assertThat(store.deleteNotificationsBefore(now.minusSeconds(180L * 86_400))).isEqualTo(1);
        assertThat(store.findNotification("old")).isEmpty();
        assertThat(store.findDelivery("d-old")).isEmpty();
        assertThat(store.findNotification("fresh")).isPresent();
        assertThat(store.findDelivery("d-fresh")).isPresent();
    }

    private static Notification notification(String id, String fingerprint, NotificationStatus status, Instant at) {
        return new Notification(id, NotificationKind.ALERT, "quota", NotificationSeverity.MAJOR, "额度", "正文",
                null, Map.of("scope", "company"), fingerprint, status, "u1", true, 1, at, at, null);
    }
}
