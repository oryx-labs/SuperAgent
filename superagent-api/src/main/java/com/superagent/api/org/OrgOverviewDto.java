package com.superagent.api.org;

import java.time.Instant;
import java.util.List;

/**
 * The organisation page in one response: how the tree is kept ({@code auto} read-only or {@code manual}), when it
 * last synced and what changed, the department tree, and every member.
 */
public record OrgOverviewDto(
        String syncMode,
        Instant lastSyncAt,
        Integer lastSyncAdded,
        Integer lastSyncUpdated,
        Integer lastSyncDisabled,
        String lastSyncStatus,
        String lastSyncError,
        String provider,
        boolean autoSyncEnabled,
        Integer syncFailures,
        Instant syncRetryAt,
        List<OrgDepartmentDto> departments,
        List<OrgMemberDto> members) {

    public boolean autoSync() {
        return "auto".equals(syncMode);
    }
}
