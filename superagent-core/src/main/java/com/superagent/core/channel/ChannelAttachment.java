package com.superagent.core.channel;

import java.time.Instant;
import java.util.UUID;

/** A file a channel message carried, and where it went in Files: the channel layer keeps the reference, not a copy. */
public record ChannelAttachment(
        String id,
        String owner,
        String channel,
        String messageId,
        String externalKey,
        String name,
        String mimeType,
        long size,
        String fileId,
        String sha256,
        String status,
        String error,
        Instant createdAt,
        /** What the audio says, once transcribed; null for other files or when transcription is unavailable. */
        String transcript) {

    public static final String SAVED = "saved";
    public static final String FAILED = "failed";
    public static final String SKIPPED = "skipped";

    public static ChannelAttachment of(String owner, String channel, String messageId, String externalKey,
                                       String name, String mimeType, long size, String fileId, String sha256,
                                       String status, String error) {
        return new ChannelAttachment(UUID.randomUUID().toString(), owner, channel, messageId, externalKey,
                name, mimeType, size, fileId, sha256, status,
                error == null || error.length() <= 990 ? error : error.substring(0, 990), Instant.now(), null);
    }

    public ChannelAttachment withTranscript(String text) {
        return new ChannelAttachment(id, owner, channel, messageId, externalKey, name, mimeType, size, fileId,
                sha256, status, error, createdAt, text);
    }
}
