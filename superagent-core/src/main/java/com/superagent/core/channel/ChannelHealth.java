package com.superagent.core.channel;

import java.time.Instant;

/** One channel's health in the current company: what the connector reports plus what the queue and inbox saw. */
public record ChannelHealth(
        String channel,
        String status,
        String lastError,
        Instant lastConnectedAt,
        Instant lastReceivedAt,
        long inbound,
        long outbound,
        long failures,
        long verifyFailures,
        Instant updatedAt) {
}
