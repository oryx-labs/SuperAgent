package com.superagent.api.notify;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Which notifications go where. Empty fields match anything. */
public record RouteDto(
        String id,
        String name,
        String kind,
        String source,
        String minSeverity,
        Map<String, String> labels,
        boolean enabled,
        List<String> channelIds,
        int repeatMinutes,
        int groupMinutes,
        List<String> recipients,
        Instant createdAt) {
}
