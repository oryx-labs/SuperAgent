package com.superagent.api.observability;

import java.time.Instant;

/** One quality signal. */
public record QualitySignalDto(String id, String type, double value, String source, Double confidence,
                               Instant createdAt) {
}
