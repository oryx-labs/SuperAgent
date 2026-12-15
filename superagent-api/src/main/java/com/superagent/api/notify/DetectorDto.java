package com.superagent.api.notify;

import java.time.Instant;

/** A periodic check's settings and what it last measured. */
public record DetectorDto(
        String key,
        boolean enabled,
        String thresholdJson,
        int intervalSeconds,
        Instant lastRunAt,
        String lastValue) {
}
