package com.superagent.core.permission;

import java.time.Instant;

/** One person in one synced group. */
public record PermissionGroupMember(String companyId, String groupId, String userId, Instant syncedAt) {
}
