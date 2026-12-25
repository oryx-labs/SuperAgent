package com.superagent.core.audit;

/**
 * Writes one audit event. Implemented by the platform's {@code AuditService}; services in every module depend on this
 * narrow interface rather than on the platform module. A broken audit write never fails the action it records.
 */
public interface AuditRecorder {

    /** The actor for work no person started (scheduled sync, background jobs). */
    String SYSTEM = "system";

    /**
     * @param actor      the user id doing it, or {@link #SYSTEM}
     * @param action     what happened (e.g. {@code user.create}, {@code role.change}, {@code org.sync})
     * @param targetType the kind of thing it happened to
     * @param targetId   its id (may be null)
     * @param targetName its name when known (may be null)
     * @param detail     a short, already-redacted description
     */
    void record(String actor, String action, String targetType, String targetId, String targetName, String detail);

    /** As {@link #record}, with the outcome as well ({@code success} / {@code failure}); the default records success. */
    default void recordOutcome(String actor, String action, String targetType, String targetId, String targetName,
                               String result, String detail) {
        record(actor, action, targetType, targetId, targetName, detail);
    }

    /** As {@link #recordOutcome}, also naming the agent the action belongs to (null: none). */
    default void recordOutcome(String actor, String action, String targetType, String targetId, String targetName,
                               String result, String detail, String agentId) {
        recordOutcome(actor, action, targetType, targetId, targetName, result, detail);
    }
}
