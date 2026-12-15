package com.superagent.api.notify;

import java.time.Instant;
import java.util.Map;

/** A maintenance window: matching notifications are held, not dropped. */
public record SilenceDto(
        String id,
        String source,
        Map<String, String> labels,
        Instant startsAt,
        Instant endsAt,
        String reason,
        String createdBy,
        Instant createdAt) {
}
