package com.superagent.core.observability;

import java.time.Instant;

/** One fact about how good a run was; {@code value} is 1 / 0 for yes-no signals, a count for rework. */
public record QualitySignal(
        String id,
        String traceId,
        String taskId,
        QualityType type,
        double value,
        String source,
        Double confidence,
        Instant createdAt) {

    public QualitySignal {
        type = type == null ? QualityType.SUCCESS : type;
        source = source == null ? "SYSTEM" : source;
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }
}
