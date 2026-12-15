package com.superagent.core.notify;

import java.time.Instant;

/**
 * One notification's trip through one channel. {@code target} is where it goes: a user id for the to-do page and
 * SMS, empty for a group robot or an endpoint. A notification × channel × target has one delivery, so a retry
 * never sends the same thing twice.
 *
 * <p>{@code leaseUntil}: while a worker is sending it, the row is {@link DeliveryState#SENDING} and leased to it.
 * If that worker dies, the lease runs out and another worker may take the row over, so a notification goes out
 * once even when several server instances are running.
 *
 * <p>{@code groupKey}: deliveries with the same key wait for the window to close and go out as one digest.
 */
public record NotificationDelivery(
        String id,
        String notificationId,
        String channelId,
        String target,
        DeliveryState state,
        int attempts,
        Instant nextAt,
        String error,
        Instant sentAt,
        Instant ackAt,
        Instant createdAt,
        Instant leaseUntil,
        String groupKey) {

    public NotificationDelivery(String id, String notificationId, String channelId, String target, DeliveryState state,
                                int attempts, Instant nextAt, String error, Instant sentAt, Instant ackAt,
                                Instant createdAt) {
        this(id, notificationId, channelId, target, state, attempts, nextAt, error, sentAt, ackAt, createdAt, null, null);
    }

    public NotificationDelivery(String id, String notificationId, String channelId, String target, DeliveryState state,
                                int attempts, Instant nextAt, String error, Instant sentAt, Instant ackAt,
                                Instant createdAt, Instant leaseUntil) {
        this(id, notificationId, channelId, target, state, attempts, nextAt, error, sentAt, ackAt, createdAt, leaseUntil,
                null);
    }

    public NotificationDelivery sent(Instant at) {
        return new NotificationDelivery(id, notificationId, channelId, target, DeliveryState.SENT, attempts + 1, at,
                null, at, ackAt, createdAt, null, groupKey);
    }

    public NotificationDelivery failed(String why, Instant retryAt) {
        String message = why == null ? "" : why.length() > 900 ? why.substring(0, 900) : why;
        return new NotificationDelivery(id, notificationId, channelId, target, DeliveryState.FAILED, attempts + 1,
                retryAt, message, sentAt, ackAt, createdAt, null, groupKey);
    }

    /** The attempt failed but another is scheduled: still pending, with the error kept for the page. */
    public NotificationDelivery retrying(String why, Instant retryAt) {
        String message = why == null ? "" : why.length() > 900 ? why.substring(0, 900) : why;
        return new NotificationDelivery(id, notificationId, channelId, target, DeliveryState.PENDING, attempts + 1,
                retryAt, message, sentAt, ackAt, createdAt, null, groupKey);
    }

    public NotificationDelivery retryNow(Instant at) {
        return new NotificationDelivery(id, notificationId, channelId, target, DeliveryState.PENDING, attempts, at,
                error, sentAt, ackAt, createdAt, null, groupKey);
    }

    public NotificationDelivery heldUntil(Instant at, String why) {
        return new NotificationDelivery(id, notificationId, channelId, target, DeliveryState.HELD, attempts, at,
                why, sentAt, ackAt, createdAt, null, groupKey);
    }

    /** Taken by one worker: the row is not due again until the lease runs out. */
    public NotificationDelivery claimed(Instant until) {
        return new NotificationDelivery(id, notificationId, channelId, target, DeliveryState.SENDING, attempts,
                nextAt, error, sentAt, ackAt, createdAt, until, groupKey);
    }

    /** Someone confirmed they saw it; the record keeps the first confirmation. */
    public NotificationDelivery acknowledged(Instant at) {
        return new NotificationDelivery(id, notificationId, channelId, target, state, attempts, nextAt, error, sentAt,
                ackAt == null ? at : ackAt, createdAt, leaseUntil, groupKey);
    }

    /** Joins a digest window: it goes out with the rest of its group when {@code at} arrives. */
    public NotificationDelivery grouped(String key, Instant at) {
        return new NotificationDelivery(id, notificationId, channelId, target, state, attempts, at, error, sentAt,
                ackAt, createdAt, leaseUntil, key);
    }
}
