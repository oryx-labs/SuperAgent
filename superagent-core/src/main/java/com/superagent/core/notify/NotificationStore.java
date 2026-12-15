package com.superagent.core.notify;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence for unified notifications: the notifications themselves, their deliveries, and the channel
 * instances, routes, silences and detectors that decide where they go. Everything is scoped to the current
 * company (fail-closed: no company, no row).
 */
public interface NotificationStore {

    // --- notifications ---

    void saveNotification(Notification notification);

    Optional<Notification> findNotification(String id);

    /** The firing alert with this fingerprint in the current company, if one is open. */
    Optional<Notification> findFiring(String fingerprint);

    /**
     * Notifications, newest activity first. Empty filters match everything; {@code status} is firing / resolved.
     */
    List<Notification> listNotifications(NotificationKind kind, NotificationSeverity severity, String source,
                                        NotificationStatus status, int limit);

    /** Alerts that have not been resolved and were last seen before {@code before} (for repeat suppression). */
    List<Notification> firingAlertsBefore(Instant before, int limit);

    /** Removes notifications (and their deliveries) last seen before {@code cutoff}; returns notifications removed. */
    int deleteNotificationsBefore(Instant cutoff);

    // --- deliveries ---

    void saveDelivery(NotificationDelivery delivery);

    Optional<NotificationDelivery> findDelivery(String id);

    Optional<NotificationDelivery> findDelivery(String notificationId, String channelId, String target);

    /** Deliveries due now, pending or held, oldest first; also one whose sender died and whose lease ran out. */
    List<NotificationDelivery> dueDeliveries(Instant now, int limit);

    /** Atomically takes a due delivery for one worker; false when another worker has it or it is not due. */
    boolean claim(String deliveryId, Instant now, Instant leaseUntil);

    /** How many messages this channel actually sent since {@code since} (for its per-minute cap). */
    int sentSince(String channelId, Instant since);

    /** Deliveries waiting in one digest window for one channel, due now. */
    List<NotificationDelivery> deliveriesInGroup(String groupKey, Instant now);

    List<NotificationDelivery> deliveriesOf(String notificationId);

    // --- channels ---

    List<ChannelInstance> channels();

    Optional<ChannelInstance> channel(String id);

    void saveChannel(ChannelInstance channel);

    void deleteChannel(String id);

    // --- routes ---

    List<NotificationRoute> routes();

    Optional<NotificationRoute> route(String id);

    void saveRoute(NotificationRoute route);

    void deleteRoute(String id);

    // --- silences ---

    List<NotificationSilence> silences();

    void saveSilence(NotificationSilence silence);

    void deleteSilence(String id);

    // --- detectors ---

    Optional<NotificationDetector> detector(String key);

    List<NotificationDetector> detectors();

    void saveDetector(NotificationDetector detector);
}
