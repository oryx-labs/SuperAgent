package com.superagent.core.project;

import java.time.Instant;

/**
 * A code repository a project works on. {@code location} is a local path or a git address; {@code delivery} is how a
 * coding task hands its work back: {@link #MERGE} into the local branch, or {@link #PR}. The last change was made by
 * {@code updatedBy}, through {@code agentId} (in that conversation or task) when an agent made it.
 *
 * <p>{@code mergeRole} is who may merge: null keeps the old behaviour (the harness delivers as configured), while a
 * value makes delivery stop and wait for a person.
 */
public record ProjectRepo(
        String id,
        String projectId,
        String name,
        String location,
        String defaultBranch,
        String delivery,
        String purpose,
        int position,
        Instant createdAt,
        Instant updatedAt,
        String updatedBy,
        String agentId,
        String sessionId,
        String taskId,
        String mergeRole) {

    public static final String MERGE = "merge";
    public static final String PR = "pr";
    public static final String MERGE_OWNER = "OWNER";
    public static final String MERGE_REVIEWER = "REVIEWER";
    public static final String MERGE_OWNER_OR_REVIEWER = "OWNER_OR_REVIEWER";

    /** A git address rather than a directory on this machine. */
    public boolean remote() {
        String l = location == null ? "" : location.strip();
        return l.matches("(?i)(https?|ssh|git)://.+") || l.matches("[\\w.-]+@[\\w.-]+:.+");
    }

    /** Delivery stops for a person instead of going through by itself. */
    public boolean humanMerge() {
        return mergeRole != null && !mergeRole.isBlank();
    }

    public ProjectRepo(String id, String projectId, String name, String location, String defaultBranch, String delivery,
                       String purpose, int position, Instant createdAt, Instant updatedAt, String updatedBy,
                       String agentId, String sessionId, String taskId) {
        this(id, projectId, name, location, defaultBranch, delivery, purpose, position, createdAt, updatedAt, updatedBy,
                agentId, sessionId, taskId, null);
    }

    public ProjectRepo(String id, String projectId, String name, String location, String defaultBranch, String delivery,
                       String purpose, int position, Instant createdAt, Instant updatedAt) {
        this(id, projectId, name, location, defaultBranch, delivery, purpose, position, createdAt, updatedAt, null, null,
                null, null, null);
    }
}
