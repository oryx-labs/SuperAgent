package com.superagent.core.org;

import java.time.Instant;

/** One run of the directory sync: what it did, or why it failed. {@code status} is {@code ok} or {@code failed}. */
public record OrgSyncRun(
        String id,
        String provider,
        Instant startedAt,
        Instant finishedAt,
        String status,
        int departments,
        int added,
        int updated,
        int disabled,
        String error) {
}
