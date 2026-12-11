package com.superagent.api.org;

import java.time.Instant;
import java.util.List;

/** One person on the organisation page: where they sit, their title, manager and account state. */
public record OrgMemberDto(
        String userId,
        String username,
        String displayName,
        String title,
        String managerUserId,
        List<String> roles,
        boolean enabled,
        Instant leftAt,
        List<Department> departments) {

    /** A department the person belongs to; exactly one has {@code primary} true when departments aren't empty. */
    public record Department(String departmentId, String name, boolean primary) {
    }
}
