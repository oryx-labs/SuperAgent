package com.superagent.api.notify;

import java.time.Instant;

/** A configured destination. Its secret configuration is never returned: only whether one is set. */
public record ChannelDto(
        String id,
        String type,
        String name,
        String target,
        boolean enabled,
        String minSeverity,
        boolean configured,
        int consecutiveFailures,
        Instant lastSuccessAt,
        String lastError,
        Instant createdAt) {
}
