package com.superagent.core.observability;

import java.time.Instant;

/** One bucket of cost by model, for trends without scanning detail. */
public record CostRollup(Instant bucketStart, String bucket, String key, int calls, double costUsd, long tokensIn,
                         long tokensOut) {
}
