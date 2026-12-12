package com.superagent.core.org;

import java.time.Instant;
import java.util.List;

/**
 * Someone the directory has and the company has no account for yet. A sync records them here instead of creating an
 * account, so an administrator decides who may sign in; activating one creates the account with the departments,
 * title and manager the directory saw.
 */
public record PendingMember(
        String id,
        String provider,
        String externalId,
        String name,
        String phone,
        String title,
        List<String> departmentExternalIds,
        String managerExternalId,
        Instant addedAt,
        Instant updatedAt) {
}
