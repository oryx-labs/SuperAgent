package com.superagent.api.notify;

import java.time.Instant;

/** One notification's trip through one channel. */
public record DeliveryDto(
        String id,
        String channelId,
        String channelName,
        String target,
        String state,
        int attempts,
        Instant nextAt,
        String error,
        Instant sentAt,
        Instant ackAt,
        Instant createdAt) {
}
