package com.superagent.api.audit;

import java.time.Instant;

/** One audit event as the audit page shows it: when, who, what, to which object, how it turned out. */
public record AuditEventDto(
        String id,
        String actor,
        String actorName,
        String action,
        String targetType,
        String targetId,
        String targetName,
        String result,
        String ip,
        String detail,
        Instant at) {
}
