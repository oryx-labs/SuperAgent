package com.superagent.api.advancement;

import java.time.Instant;

/** One thing advancement did (or chose not to do) for a work item: the read-only record behind the page. */
public record AdvancementRunDto(String id, String type, String refId, String owner, String waitKind, String action,
                                String reason, String detail, Instant at) {}
