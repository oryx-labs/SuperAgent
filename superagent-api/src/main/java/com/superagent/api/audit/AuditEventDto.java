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
        Instant at,
        /** The agent the action belongs to (a permission decision it asked for), or null. */
        String agentId) {

    public AuditEventDto(String id, String actor, String actorName, String action, String targetType, String targetId,
                         String targetName, String result, String ip, String detail, Instant at) {
        this(id, actor, actorName, action, targetType, targetId, targetName, result, ip, detail, at, null);
    }
}
