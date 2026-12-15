package com.superagent.api.observability;

import java.time.Instant;
import java.util.Map;

/** One model call, with the price snapshot used at the time. */
public record ObsModelCallDto(
        String id,
        String spanId,
        String model,
        String provider,
        Map<String, Object> priceSnapshot,
        long tokensIn,
        long tokensOut,
        long tokensCacheRead,
        long tokensCacheWrite,
        double costUsd,
        Integer ttftMs,
        Integer totalMs,
        String status,
        String errorCode,
        Instant createdAt) {
}
