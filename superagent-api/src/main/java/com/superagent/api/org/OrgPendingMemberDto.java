package com.superagent.api.org;

import java.time.Instant;
import java.util.List;

/**
 * Someone the directory knows and no account exists for yet: what the sync saw, for the administrators who decide
 * who may sign in. {@code departments} are names; {@code manager} is the name of their direct manager, when known.
 */
public record OrgPendingMemberDto(
        String id,
        String name,
        String phone,
        String title,
        List<String> departments,
        String manager,
        Instant addedAt) {
}
