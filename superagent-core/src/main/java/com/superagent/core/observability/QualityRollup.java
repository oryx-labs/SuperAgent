package com.superagent.core.observability;

import java.time.Instant;

/** One bucket of quality signals of one type, for one kind of work on one model (null: not known). */
public record QualityRollup(Instant bucketStart, String bucket, String flow, String model, String type, int count,
                            double sum) {
}
