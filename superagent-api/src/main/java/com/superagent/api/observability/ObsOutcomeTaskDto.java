package com.superagent.api.observability;

import java.time.Instant;

/** One task behind an outcome count: {@code value} is the signal's (how many issues it was delivered with). */
public record ObsOutcomeTaskDto(String taskId, String traceId, String title, double value, Instant endedAt) {
}
