package com.superagent.api.observability;

/** One model's row on the model page. */
public record ObsModelRowDto(
        String model,
        String provider,
        int calls,
        double costUsd,
        long tokensIn,
        long tokensOut,
        long tokensCacheRead,
        long tokensCacheWrite,
        double errorRate,
        long avgMs,
        long p95Ms) {
}
