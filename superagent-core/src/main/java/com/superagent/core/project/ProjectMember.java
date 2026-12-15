package com.superagent.core.project;

import java.time.Instant;

/** One person in a project; removing someone keeps the row, inactive. */
public record ProjectMember(String projectId, String username, String addedBy, boolean active, Instant createdAt,
                            Instant updatedAt, ProjectMemberRole role) {

    public ProjectMember {
        role = role == null ? ProjectMemberRole.MEMBER : role;
    }

    /** Members from before roles existed are plain members. */
    public ProjectMember(String projectId, String username, String addedBy, boolean active, Instant createdAt,
                         Instant updatedAt) {
        this(projectId, username, addedBy, active, createdAt, updatedAt, ProjectMemberRole.MEMBER);
    }

    public boolean reviewer() {
        return role == ProjectMemberRole.REVIEWER;
    }
}
