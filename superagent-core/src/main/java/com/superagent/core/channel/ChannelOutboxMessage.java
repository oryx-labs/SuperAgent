package com.superagent.core.channel;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One outgoing message waiting for its channel. The queue owns delivery state; {@code idempotencyKey} keeps a
 * repeated enqueue from sending twice, and {@code approved} is what the send policy checks for a proactive send.
 */
public record ChannelOutboxMessage(
        String id,
        String owner,
        String channel,
        String body,
        ChannelSendOrigin origin,
        boolean approved,
        String idempotencyKey,
        String status,
        int attempts,
        Instant nextAt,
        String externalId,
        String error,
        Instant createdAt,
        Instant updatedAt,
        /** text | markdown; a channel without markdown sends it as text. */
        String format,
        /** bot | employee: whose identity the message goes out as. */
        String senderIdentity,
        /** Files ids (comma-separated) to send alongside the body; null when there are none. */
        String attachments,
        /**
         * Where inside the channel it goes — a thread, or the message it answers (Slack ts, QQ msg_id); null: the
         * channel's default destination for the owner.
         */
        String destination) {

    public static final String PENDING = "pending";
    public static final String PROPOSED = "proposed";
    public static final String SENDING = "sending";
    public static final String SENT = "sent";
    public static final String FAILED = "failed";
    public static final String REJECTED = "rejected";
    public static final String TEXT = "text";
    public static final String MARKDOWN = "markdown";
    /** A native card: Feishu interactive, DingTalk / WeCom markdown with a title. */
    public static final String CARD = "card";
    public static final String BOT = "bot";
    public static final String EMPLOYEE = "employee";

    public static ChannelOutboxMessage pending(String owner, String channel, String body, ChannelSendOrigin origin,
                                               boolean approved, String idempotencyKey) {
        return pending(owner, channel, body, origin, approved, idempotencyKey, TEXT, BOT, null, null);
    }

    public static ChannelOutboxMessage pending(String owner, String channel, String body, ChannelSendOrigin origin,
                                               boolean approved, String idempotencyKey, String format) {
        return pending(owner, channel, body, origin, approved, idempotencyKey, format, BOT, null, null);
    }

    public static ChannelOutboxMessage pending(String owner, String channel, String body, ChannelSendOrigin origin,
                                               boolean approved, String idempotencyKey, String format,
                                               String senderIdentity) {
        return pending(owner, channel, body, origin, approved, idempotencyKey, format, senderIdentity, null, null);
    }

    public static ChannelOutboxMessage pending(String owner, String channel, String body, ChannelSendOrigin origin,
                                               boolean approved, String idempotencyKey, String format,
                                               String senderIdentity, String attachments) {
        return pending(owner, channel, body, origin, approved, idempotencyKey, format, senderIdentity, attachments, null);
    }

    /** An unapproved proactive message waits as {@link #PROPOSED} until someone approves it. */
    public static ChannelOutboxMessage pending(String owner, String channel, String body, ChannelSendOrigin origin,
                                               boolean approved, String idempotencyKey, String format,
                                               String senderIdentity, String attachments, String destination) {
        Instant now = Instant.now();
        String text = body == null ? "" : body;
        return new ChannelOutboxMessage(UUID.randomUUID().toString(), owner, channel,
                text.length() > 4000 ? text.substring(0, 4000) : text, origin, approved, idempotencyKey,
                approved || origin != ChannelSendOrigin.PROACTIVE ? PENDING : PROPOSED, 0, now, null, null, now, now,
                format == null ? TEXT : format, senderIdentity == null ? BOT : senderIdentity, attachments,
                blank(destination));
    }

    /** Approves a proposal: it goes out on the next tick. */
    public ChannelOutboxMessage approve() {
        return new ChannelOutboxMessage(id, owner, channel, body, origin, true, idempotencyKey, PENDING,
                attempts, Instant.now(), externalId, null, createdAt, Instant.now(), format, senderIdentity, attachments,
                destination);
    }

    /** A proposal nobody approved: kept as a record, never sent. */
    public ChannelOutboxMessage rejected(String why) {
        return new ChannelOutboxMessage(id, owner, channel, body, origin, false, idempotencyKey, REJECTED,
                attempts, nextAt, externalId, clip(why), createdAt, Instant.now(), format, senderIdentity, attachments,
                destination);
    }

    /** The Files ids this message carries. */
    public List<String> attachmentIds() {
        return attachments == null || attachments.isBlank()
                ? List.of() : List.of(attachments.split(","));
    }

    public ChannelOutboxMessage sent(String channelMessageId) {
        return new ChannelOutboxMessage(id, owner, channel, body, origin, approved, idempotencyKey, SENT,
                attempts, nextAt, channelMessageId, null, createdAt, Instant.now(), format, senderIdentity, attachments,
                destination);
    }

    /** The channel is pacing its sends: stays pending, not counted as a failed attempt. */
    public ChannelOutboxMessage deferred(Instant next) {
        return new ChannelOutboxMessage(id, owner, channel, body, origin, approved, idempotencyKey, PENDING,
                attempts, next, externalId, error, createdAt, Instant.now(), format, senderIdentity, attachments,
                destination);
    }

    /** Back to the queue for another try; {@code attempts} counts the try that just failed. */
    public ChannelOutboxMessage retryAfter(Instant next, String why) {
        return new ChannelOutboxMessage(id, owner, channel, body, origin, approved, idempotencyKey, PENDING,
                attempts + 1, next, null, clip(why), createdAt, Instant.now(), format, senderIdentity, attachments,
                destination);
    }

    public ChannelOutboxMessage failed(String why) {
        return new ChannelOutboxMessage(id, owner, channel, body, origin, approved, idempotencyKey, FAILED,
                attempts + 1, nextAt, null, clip(why), createdAt, Instant.now(), format, senderIdentity, attachments,
                destination);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String clip(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > 990 ? s.substring(0, 990) : s;
    }
}
