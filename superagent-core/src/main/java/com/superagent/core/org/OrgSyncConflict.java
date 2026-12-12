package com.superagent.core.org;

import java.time.Instant;

/**
 * One thing a directory sync could not settle on its own: a person whose name matches an existing account but whose
 * phone differs, a manager the directory no longer has, a department that isn't there. Open ones are shown to an
 * administrator, who dismisses them or binds the external identity to an account; resolved ones stay as history.
 */
public record OrgSyncConflict(
        String id,
        String provider,
        String type,
        String externalId,
        String name,
        String detail,
        String status,
        String resolution,
        String resolvedBy,
        Instant createdAt,
        Instant updatedAt) {

    public static final String OPEN = "open";
    public static final String RESOLVED = "resolved";

    public OrgSyncConflict resolve(String resolution, String by, Instant now) {
        return new OrgSyncConflict(id, provider, type, externalId, name, detail, RESOLVED, resolution, by,
                createdAt, now);
    }
}
