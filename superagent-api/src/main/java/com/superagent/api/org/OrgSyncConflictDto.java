package com.superagent.api.org;

import java.time.Instant;

/** One unresolved directory sync conflict shown on the organisation page. */
public record OrgSyncConflictDto(
        String id,
        String type,
        String name,
        String detail,
        String status,
        Instant createdAt) {
}
