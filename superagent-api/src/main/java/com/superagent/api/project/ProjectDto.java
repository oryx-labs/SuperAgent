package com.superagent.api.project;

import java.time.Instant;
import java.util.List;

/** A project as its members see it: who is in it, its lead agent (the one agent it has), and how much it has produced. */
public record ProjectDto(
        String id,
        String name,
        String description,
        String owner,
        String ownerName,
        String status,
        boolean mine,
        List<Member> members,
        List<Department> departments,
        String leadAgentId,
        int taskCount,
        int fileCount,
        Instant createdAt,
        Instant updatedAt,
        Instant archivedAt) {

    public record Member(String username, String displayName, boolean owner, String role) {

        /** Members from before roles existed are plain members. */
        public Member(String username, String displayName, boolean owner) {
            this(username, displayName, owner, "member");
        }
    }

    /** A department the project is visible to, for people in it who aren't members. */
    public record Department(String id, String name) {
    }
}
