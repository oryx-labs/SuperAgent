package com.superagent.core.observability;

import java.time.Instant;

/** One bucket of latency percentiles for one segment (for now, the whole trace). */
public record LatencyRollup(Instant bucketStart, String bucket, String segment, int count, long p50Ms, long p95Ms,
                            long p99Ms) {
}
