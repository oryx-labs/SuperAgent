package com.superagent.api.observability;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A task's X-ray: the trace, its timeline and what it spent. */
public record ObsTraceDto(
        String id,
        String kind,
        String subjectId,
        String userId,
        String agentId,
        String projectId,
        Instant startedAt,
        Instant endedAt,
        long durationMs,
        String status,
        Map<String, Object> summary,
        List<ObsSpanDto> spans,
        List<ObsModelCallDto> modelCalls,
        List<QualitySignalDto> quality) {
}
