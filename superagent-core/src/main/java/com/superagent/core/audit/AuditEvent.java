package com.superagent.core.audit;

import java.time.Instant;

/**
 * One security-relevant action a company left a trace of: who did it, what they did, to which object, and how it
 * turned out. {@code actorType} is {@link #USER} for people; {@code result} says whether it succeeded.
 */
public record AuditEvent(
        String id,
        String actor,
        String actorName,
        String actorType,
        String action,
        String targetType,
        String targetId,
        String targetName,
        String result,
        String ip,
        String userAgent,
        String detail,
        Instant createdAt,
        /** The agent the action belongs to (a permission decision it asked for), or null. */
        String agentId) {

    /** The shape before events named an agent. */
    public AuditEvent(String id, String actor, String actorName, String actorType, String action, String targetType,
                      String targetId, String targetName, String result, String ip, String userAgent, String detail,
                      Instant createdAt) {
        this(id, actor, actorName, actorType, action, targetType, targetId, targetName, result, ip, userAgent, detail,
                createdAt, null);
    }

    public static final String USER = "user";
    public static final String SUCCESS = "success";
    public static final String FAILURE = "failure";

    /** The whole company's audit (admins), still scoped by the tenant at the store. */
    public static AuditEvent byUser(String id, String actor, String actorName, String action,
                                    String targetType, String targetId, String targetName, String detail) {
        return new AuditEvent(id, actor, actorName, USER, action, targetType, targetId, targetName,
                SUCCESS, null, null, detail, Instant.now());
    }
}
