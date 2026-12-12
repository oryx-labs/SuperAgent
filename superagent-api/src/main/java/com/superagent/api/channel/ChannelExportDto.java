package com.superagent.api.channel;

import java.time.Instant;

/** One received message in an audited compliance export. */
public record ChannelExportDto(
        String id,
        String owner,
        String channel,
        String chatName,
        String chatType,
        String senderName,
        String text,
        String projectId,
        Instant occurredAt,
        Instant receivedAt) {
}
