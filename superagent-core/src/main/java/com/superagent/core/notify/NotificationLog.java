package com.superagent.core.notify;

import java.time.Instant;
import java.util.UUID;

/**
 * One attempt to tell a person something, through one channel: kept so administrators can see what went out, where,
 * and what failed — and so a channel that is down can be retried without sending the same notice twice.
 */
public record NotificationLog(String id, String owner, String channel, String body, String status, String error,
                              Instant createdAt, Instant sentAt) {

    public static final String PENDING = "pending";
    public static final String SENT = "sent";
    /** The recipient opened it, when the channel reports reads (Feishu does). */
    public static final String READ = "read";
    /** Not sent: the company's do-not-disturb window or hourly cap held it back. */
    public static final String HELD = "held";
    public static final String FAILED = "failed";

    public static NotificationLog pending(String owner, String channel, String body) {
        return new NotificationLog(UUID.randomUUID().toString(), owner, channel, body, PENDING, null, Instant.now(), null);
    }

    public NotificationLog sent() {
        return new NotificationLog(id, owner, channel, body, SENT, null, createdAt, Instant.now());
    }

    /** The recipient read it: the channel said so, after it was sent. */
    public NotificationLog read() {
        return new NotificationLog(id, owner, channel, body, READ, null, createdAt, sentAt);
    }

    /** Held back by a delivery rule (do-not-disturb, hourly cap); it never went out. */
    public NotificationLog held(String why) {
        String error = why == null ? "" : why.length() > 990 ? why.substring(0, 990) : why;
        return new NotificationLog(id, owner, channel, body, HELD, error, createdAt, null);
    }

    public NotificationLog failed(String why) {
        String error = why == null ? "" : why.length() > 990 ? why.substring(0, 990) : why;
        return new NotificationLog(id, owner, channel, body, FAILED, error, createdAt, null);
    }
}
