package com.superagent.api.org;

import java.util.List;

/** One department node as the organisation page shows it; {@code children} nests the tree. */
public record OrgDepartmentDto(
        String id,
        String name,
        String parentId,
        int sortOrder,
        String managerUserId,
        String managerName,
        String provider,
        String externalId,
        int memberCount,
        List<OrgDepartmentDto> children) {
}
