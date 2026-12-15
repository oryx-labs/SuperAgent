package com.superagent.api.observability;

import java.time.Instant;
import java.util.Map;

/** One step of a run. */
public record ObsSpanDto(
        String id,
        String parentSpanId,
        String kind,
        String name,
        String step,
        int attempt,
        Instant startedAt,
        Instant endedAt,
        long durationMs,
        String status,
        String errorCode,
        String model,
        String provider,
        Long tokensIn,
        Long tokensOut,
        Long tokensCacheRead,
        Long tokensCacheWrite,
        Double costUsd,
        Map<String, Object> attributes,
        double sampleRate) {
}
