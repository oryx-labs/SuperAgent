package com.superagent.notify;

import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.DeliveryState;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationDelivery;
import com.superagent.core.notify.NotificationDetector;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationRoute;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationSilence;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.notify.NotificationStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Publishing, dedupe, routing, silences and delivery queuing, against an in-memory store. */
class NotifyServiceTest {

    @TempDir
    Path dir;

    private final FakeStore store = new FakeStore();
    private final com.superagent.core.org.OrgStore org = mock(com.superagent.core.org.OrgStore.class);
    private final List<String> sent = new ArrayList<>();
    private NotifyService service;

    @BeforeEach
    void setUp() {
        UserStore users = mock(UserStore.class);
        User admin = mock(User.class);
        when(admin.id()).thenReturn("admin");
        when(admin.enabled()).thenReturn(true);
        when(admin.isAdmin()).thenReturn(true);
        when(users.listUsers()).thenReturn(List.of(admin));

        NotifyChannel webhook = new NotifyChannel() {
            @Override
            public ChannelType type() {
                return ChannelType.WEBHOOK;
            }

            @Override
            public void send(ChannelInstance channel, Notification notification, String config, String target) {
                sent.add(notification.id());
            }
        };
        NotifyChannel inapp = new NotifyChannel() {
            @Override
            public ChannelType type() {
                return ChannelType.INAPP;
            }

            @Override
            public void send(ChannelInstance channel, Notification notification, String config, String target) {
                sent.add(target);
            }
        };
        SecretCipher cipher = new SecretCipher("", dir.resolve("secret.key").toString());
        service = new NotifyService(store, List.of(webhook, inapp), new NotifySecrets(cipher), users,
                org, new NotifyProperties());
    }

    @Test
    void reportsOfOneConditionAreOneAlertThatCounts() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        Notification first = service.record(alert("fp-1", NotificationSeverity.MAJOR).withInapp(false));
        Notification second = service.record(alert("fp-1", NotificationSeverity.MAJOR).withInapp(false));

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.count()).isEqualTo(2);
        assertThat(second.status()).isEqualTo(NotificationStatus.FIRING);
        assertThat(store.notifications).hasSize(1);
        assertThat(store.deliveriesOf(first.id())).hasSize(1);
    }

    @Test
    void resolvingClosesTheAlertAndQueuesOneRecoveryMessage() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        Notification alert = service.record(alert("fp-2", NotificationSeverity.MAJOR).withInapp(false));
        service.resolve("fp-2", "条件已恢复");

        Notification closed = store.findNotification(alert.id()).orElseThrow();
        assertThat(closed.status()).isEqualTo(NotificationStatus.RESOLVED);
        assertThat(closed.resolvedAt()).isNotNull();
        NotificationDelivery delivery = store.deliveriesOf(alert.id()).get(0);
        assertThat(delivery.state()).isEqualTo(DeliveryState.PENDING);
        assertThat(delivery.attempts()).isZero();
        assertThat(store.findFiring("fp-2")).isEmpty();
    }

    @Test
    void aNoticeStaysInTheProductUntilARouteTakesItOutside() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        Notification quiet = service.record(NotificationMessage
                .notice("notice", NotificationSeverity.INFO, "任务完成", "结果已生成", "notice:fp-quiet")
                .withRecipient("admin").withInapp(false));
        assertThat(store.deliveriesOf(quiet.id())).isEmpty(); // recorded, not sent anywhere

        // The administrator turns this source on: from then on it goes out, and the record keeps every delivery.
        store.saveRoute(new NotificationRoute("r1", "通知外发", NotificationKind.NOTICE, "notice",
                NotificationSeverity.INFO, Map.of(), true, List.of("c1"), 0, Instant.now()));
        Notification sent = service.record(NotificationMessage
                .notice("notice", NotificationSeverity.INFO, "任务完成", "结果已生成", "notice:fp-sent")
                .withRecipient("admin").withInapp(false));

        assertThat(store.deliveriesOf(sent.id())).extracting(NotificationDelivery::channelId).containsExactly("c1");
    }

    @Test
    void aRouteCanSendItToADepartmentsManager() {
        store.saveChannel(new ChannelInstance("inapp", ChannelType.INAPP, "站内", null, true, null,
                NotificationSeverity.INFO, 0, null, null, Instant.now()));
        when(org.department("d1")).thenReturn(Optional.of(new com.superagent.core.org.Department("d1", "manual",
                "d1", "后端组", null, 0, "m1", Instant.now(), Instant.now())));
        store.saveRoute(new NotificationRoute("r1", "部门负责人", NotificationKind.ALERT, null,
                NotificationSeverity.INFO, Map.of(), true, List.of("inapp"), 0, 0, List.of("DEPT:d1"),
                Instant.now()));

        Notification n = service.record(alert("fp-dept", NotificationSeverity.MAJOR));

        assertThat(store.deliveriesOf(n.id())).extracting(NotificationDelivery::target).containsExactly("m1");
    }

    @Test
    void aRouteDecidesWhichChannelsGetIt() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        store.saveChannel(channel("c2", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        store.saveRoute(new NotificationRoute("r1", "只看 c2", null, null, NotificationSeverity.INFO, Map.of(), true,
                List.of("c2"), 0, Instant.now()));

        Notification n = service.record(alert("fp-3", NotificationSeverity.MAJOR).withInapp(false));

        assertThat(store.deliveriesOf(n.id())).extracting(NotificationDelivery::channelId).containsExactly("c2");
    }

    @Test
    void aSilenceHoldsTheDeliveryInsteadOfDroppingIt() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        Instant now = Instant.now();
        store.saveSilence(new NotificationSilence("s1", "test", Map.of(), now, now.plus(1, ChronoUnit.HOURS),
                "维护窗口", "admin", now));

        Notification n = service.record(alert("fp-4", NotificationSeverity.MAJOR).withInapp(false));

        NotificationDelivery delivery = store.deliveriesOf(n.id()).get(0);
        assertThat(delivery.state()).isEqualTo(DeliveryState.HELD);
        assertThat(delivery.nextAt()).isAfter(now);
    }

    @Test
    void aChannelBelowItsMinimumSeverityIsLeftAlone() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.CRITICAL));

        Notification n = service.record(alert("fp-5", NotificationSeverity.MAJOR).withInapp(false));

        assertThat(store.deliveriesOf(n.id())).isEmpty();
    }

    @Test
    void deliveriesInOneWindowWaitForTheDigest() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        store.saveRoute(new NotificationRoute("r1", "窗口", null, null, NotificationSeverity.INFO, Map.of(), true,
                List.of("c1"), 0, 5, Instant.now()));

        Notification n = service.record(alert("fp-window", NotificationSeverity.MAJOR).withInapp(false));

        NotificationDelivery delivery = store.deliveriesOf(n.id()).get(0);
        assertThat(delivery.groupKey()).contains("c1");
        assertThat(delivery.nextAt()).isAfter(Instant.now());
    }

    @Test
    void anAlertForTheAdminsAlsoLandsOnTheToDoPage() {
        Notification n = service.record(alert("fp-6", NotificationSeverity.MAJOR));

        assertThat(store.deliveriesOf(n.id())).anySatisfy(d -> {
            assertThat(d.channelId()).isEqualTo("inapp");
            assertThat(d.target()).isEqualTo("admin");
        });
    }

    @Test
    void acknowledgingADeliveryIsVisibleOnTheRecordAndStopsRepeats() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        Notification n = service.record(alert("fp-ack", NotificationSeverity.MAJOR).withInapp(false));
        NotificationDelivery delivery = store.deliveriesOf(n.id()).get(0);

        service.ack(delivery.id());

        assertThat(store.findDelivery(delivery.id()).orElseThrow().ackAt()).isNotNull();
        assertThat(service.get(n.id()).acked()).isTrue();
        assertThat(service.get(n.id()).ackAt()).isNotNull();
    }

    @Test
    void aWebhookAckByIdConfirmsTheWholeNotification() {
        store.saveChannel(channel("c1", ChannelType.WEBHOOK, NotificationSeverity.INFO));
        Notification n = service.record(alert("fp-hook", NotificationSeverity.MAJOR).withInapp(false));
        NotificationDelivery delivery = store.deliveriesOf(n.id()).get(0);

        assertThat(service.ackByToken(delivery.id())).contains(n.id());
        assertThat(service.get(n.id()).acked()).isTrue();
        assertThat(service.ackByToken("no-such-delivery")).isEmpty();
    }

    @Test
    void anAlertWithoutFingerprintIsRefused() {
        assertThatThrownBy(() -> service.record(new NotificationMessage(NotificationKind.ALERT, "test",
                NotificationSeverity.MAJOR, "t", "b", null, Map.of(), null, null, false)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static NotificationMessage alert(String fingerprint, NotificationSeverity severity) {
        return NotificationMessage.alert("test", severity, "标题 " + fingerprint, "正文", fingerprint);
    }

    private static ChannelInstance channel(String id, ChannelType type, NotificationSeverity min) {
        return new ChannelInstance(id, type, id, "https://example.com/hook", true, null, min, 0, null, null,
                Instant.now());
    }

    /** The smallest store the service needs; maps keep insertion order so tests read naturally. */
    static final class FakeStore implements NotificationStore {

        final Map<String, Notification> notifications = new LinkedHashMap<>();
        final Map<String, NotificationDelivery> deliveries = new LinkedHashMap<>();
        final Map<String, ChannelInstance> channels = new LinkedHashMap<>();
        final Map<String, NotificationRoute> routes = new LinkedHashMap<>();
        final Map<String, NotificationSilence> silences = new LinkedHashMap<>();
        final Map<String, NotificationDetector> detectors = new HashMap<>();

        @Override
        public void saveNotification(Notification notification) {
            notifications.put(notification.id(), notification);
        }

        @Override
        public Optional<Notification> findNotification(String id) {
            return Optional.ofNullable(notifications.get(id));
        }

        @Override
        public Optional<Notification> findFiring(String fingerprint) {
            return notifications.values().stream()
                    .filter(n -> n.status() == NotificationStatus.FIRING && fingerprint.equals(n.fingerprint()))
                    .findFirst();
        }

        @Override
        public List<Notification> listNotifications(NotificationKind kind, NotificationSeverity severity, String source,
                                                    NotificationStatus status, int limit) {
            return notifications.values().stream()
                    .filter(n -> kind == null || n.kind() == kind)
                    .filter(n -> severity == null || n.severity() == severity)
                    .filter(n -> source == null || source.equals(n.source()))
                    .filter(n -> status == null || n.status() == status)
                    .sorted(Comparator.comparing(Notification::lastAt).reversed())
                    .limit(limit).toList();
        }

        @Override
        public List<Notification> firingAlertsBefore(Instant before, int limit) {
            return notifications.values().stream()
                    .filter(n -> n.status() == NotificationStatus.FIRING && n.lastAt().isBefore(before))
                    .limit(limit).toList();
        }

        @Override
        public int deleteNotificationsBefore(Instant cutoff) {
            List<String> gone = notifications.values().stream()
                    .filter(n -> n.lastAt().isBefore(cutoff)).map(Notification::id).toList();
            gone.forEach(id -> {
                notifications.remove(id);
                deliveries.values().removeIf(d -> d.notificationId().equals(id));
            });
            return gone.size();
        }

        @Override
        public void saveDelivery(NotificationDelivery delivery) {
            deliveries.put(delivery.id(), delivery);
        }

        @Override
        public Optional<NotificationDelivery> findDelivery(String id) {
            return Optional.ofNullable(deliveries.get(id));
        }

        @Override
        public Optional<NotificationDelivery> findDelivery(String notificationId, String channelId, String target) {
            return deliveries.values().stream()
                    .filter(d -> d.notificationId().equals(notificationId) && d.channelId().equals(channelId)
                            && d.target().equals(target))
                    .findFirst();
        }

        @Override
        public List<NotificationDelivery> dueDeliveries(Instant now, int limit) {
            return deliveries.values().stream()
                    .filter(d -> !d.nextAt().isAfter(now))
                    .filter(d -> d.state() == DeliveryState.PENDING || d.state() == DeliveryState.HELD
                            || (d.state() == DeliveryState.SENDING
                                && (d.leaseUntil() == null || !d.leaseUntil().isAfter(now))))
                    .sorted(Comparator.comparing(NotificationDelivery::nextAt)).limit(limit).toList();
        }

        @Override
        public List<NotificationDelivery> deliveriesInGroup(String groupKey, Instant now) {
            return deliveries.values().stream()
                    .filter(d -> groupKey.equals(d.groupKey()) && !d.nextAt().isAfter(now)
                            && (d.state() == DeliveryState.PENDING || d.state() == DeliveryState.HELD))
                    .toList();
        }

        public int sentSince(String channelId, Instant since) {
            return (int) deliveries.values().stream()
                    .filter(d -> d.channelId().equals(channelId) && d.state() == DeliveryState.SENT
                            && d.sentAt() != null && !d.sentAt().isBefore(since))
                    .count();
        }

        @Override
        public boolean claim(String deliveryId, Instant now, Instant leaseUntil) {
            NotificationDelivery d = deliveries.get(deliveryId);
            if (d == null || d.nextAt().isAfter(now)) {
                return false;
            }
            boolean due = d.state() == DeliveryState.PENDING || d.state() == DeliveryState.HELD
                    || (d.state() == DeliveryState.SENDING && (d.leaseUntil() == null || !d.leaseUntil().isAfter(now)));
            if (!due) {
                return false;
            }
            deliveries.put(deliveryId, d.claimed(leaseUntil));
            return true;
        }

        @Override
        public List<NotificationDelivery> deliveriesOf(String notificationId) {
            return deliveries.values().stream().filter(d -> d.notificationId().equals(notificationId)).toList();
        }

        @Override
        public List<ChannelInstance> channels() {
            return List.copyOf(channels.values());
        }

        @Override
        public Optional<ChannelInstance> channel(String id) {
            return Optional.ofNullable(channels.get(id));
        }

        @Override
        public void saveChannel(ChannelInstance channel) {
            channels.put(channel.id(), channel);
        }

        @Override
        public void deleteChannel(String id) {
            channels.remove(id);
        }

        @Override
        public List<NotificationRoute> routes() {
            return List.copyOf(routes.values());
        }

        @Override
        public Optional<NotificationRoute> route(String id) {
            return Optional.ofNullable(routes.get(id));
        }

        @Override
        public void saveRoute(NotificationRoute route) {
            routes.put(route.id(), route);
        }

        @Override
        public void deleteRoute(String id) {
            routes.remove(id);
        }

        @Override
        public List<NotificationSilence> silences() {
            return List.copyOf(silences.values());
        }

        @Override
        public void saveSilence(NotificationSilence silence) {
            silences.put(silence.id(), silence);
        }

        @Override
        public void deleteSilence(String id) {
            silences.remove(id);
        }

        @Override
        public Optional<NotificationDetector> detector(String key) {
            return Optional.ofNullable(detectors.get(key));
        }

        @Override
        public List<NotificationDetector> detectors() {
            return List.copyOf(detectors.values());
        }

        @Override
        public void saveDetector(NotificationDetector detector) {
            detectors.put(detector.key(), detector);
        }
    }
}
