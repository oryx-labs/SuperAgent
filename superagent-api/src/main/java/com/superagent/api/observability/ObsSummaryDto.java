package com.superagent.api.observability;

import java.time.Instant;

/** Company overview for a range: cost, volume, success and p95. */
public record ObsSummaryDto(
        Instant from,
        Instant to,
        int traces,
        int done,
        int failed,
        int running,
        double successRate,
        double costUsd,
        long tokensIn,
        long tokensOut,
        long p95Ms,
        /** Past the detail's retention the counts and cost came from the daily rollups; p95 is the detail's only. */
        boolean fromRollups,
        /** Writes this server dropped for the company since it started (its queue was full): numbers may be short. */
        long droppedWrites) {
}
