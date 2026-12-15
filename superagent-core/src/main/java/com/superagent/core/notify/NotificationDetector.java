package com.superagent.core.notify;

import java.time.Instant;

/**
 * A periodic check's company-level settings. {@code thresholdJson} is the detector's own small JSON object, so a
 * new detector needs no schema change; {@code lastValue} is what the last run measured, shown on the settings page.
 */
public record NotificationDetector(
        String key,
        boolean enabled,
        String thresholdJson,
        int intervalSeconds,
        Instant lastRunAt,
        String lastValue) {

    public NotificationDetector {
        thresholdJson = thresholdJson == null || thresholdJson.isBlank() ? "{}" : thresholdJson;
        intervalSeconds = intervalSeconds <= 0 ? 60 : intervalSeconds;
    }

    public NotificationDetector ran(Instant at, String value) {
        return new NotificationDetector(key, enabled, thresholdJson, intervalSeconds, at, value);
    }
}
