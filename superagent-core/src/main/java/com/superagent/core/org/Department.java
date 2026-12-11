package com.superagent.core.org;

import java.time.Instant;

/**
 * One node of the company's department tree. {@code parentId} null is a root. {@code provider} says where the
 * department came from ({@code manual} when made here, the directory's name once synced); {@code externalId} is
 * its id there, unique per provider within the company.
 */
public record Department(
        String id,
        String provider,
        String externalId,
        String name,
        String parentId,
        int sortOrder,
        String managerUserId,
        Instant createdAt,
        Instant updatedAt) {

    /** A department made here: its own id is also its external id, so the unique key holds. */
    public static Department manual(String id, String name, String parentId, int sortOrder, String managerUserId,
                                    Instant now) {
        return new Department(id, "manual", id, name, parentId, sortOrder, managerUserId, now, now);
    }
}
