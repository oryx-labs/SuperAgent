package com.superagent.api.observability;

import java.time.Instant;

/** One day from the rollups: kept far longer than detail, so long ranges still have a trend. */
public record ObsTrendRowDto(Instant day, int calls, double costUsd, int runs, long p95Ms) {
}
