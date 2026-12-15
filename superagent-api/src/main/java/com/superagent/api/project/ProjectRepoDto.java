package com.superagent.api.project;

import java.time.Instant;

/**
 * A code repository a project works on; {@code delivery} is merge or pr. The last change: who, when, and through
 * which agent if one made it.
 */
public record ProjectRepoDto(String id, String name, String location, String defaultBranch, String delivery, String purpose,
                             String updatedBy, String updatedByName, Instant updatedAt, String agentId, String agentName,
                             /** Where the viewer keeps it on their own computer (null: not said). */
                             String myPath,
                             /** OWNER / REVIEWER / OWNER_OR_REVIEWER when a person must merge; null: the old automatic delivery. */
                             String mergeRole) {

    public ProjectRepoDto(String id, String name, String location, String defaultBranch, String delivery, String purpose,
                          String updatedBy, String updatedByName, Instant updatedAt, String agentId, String agentName,
                          String myPath) {
        this(id, name, location, defaultBranch, delivery, purpose, updatedBy, updatedByName, updatedAt, agentId, agentName,
                myPath, null);
    }

    public ProjectRepoDto(String id, String name, String location, String defaultBranch, String delivery, String purpose,
                          String updatedBy, String updatedByName, Instant updatedAt, String agentId, String agentName) {
        this(id, name, location, defaultBranch, delivery, purpose, updatedBy, updatedByName, updatedAt, agentId, agentName,
                null, null);
    }
}
