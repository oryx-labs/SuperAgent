package com.superagent.core.observability;

import java.time.Instant;
import java.util.Map;

/**
 * One task or conversation turn. {@code id} is derived ({@code task:<taskId>}, {@code turn:<session>:<message>}),
 * so no module has to carry a separate id. {@code summary} is a small, controlled map (cost, tokens, durations).
 */
public record ObsTrace(
        String id,
        String kind,
        String subjectId,
        String userId,
        String agentId,
        String projectId,
        Instant startedAt,
        Instant endedAt,
        ObsStatus status,
        Map<String, Object> summary) {

    public ObsTrace {
        kind = kind == null ? "TASK" : kind;
        startedAt = startedAt == null ? Instant.now() : startedAt;
        status = status == null ? ObsStatus.RUNNING : status;
        summary = summary == null ? Map.of() : Map.copyOf(summary);
    }

    public ObsTrace ended(ObsStatus newStatus, Map<String, Object> newSummary) {
        return new ObsTrace(id, kind, subjectId, userId, agentId, projectId, startedAt, Instant.now(), newStatus,
                newSummary == null ? summary : newSummary);
    }
}
