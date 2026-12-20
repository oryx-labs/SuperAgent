package com.superagent.core.permission;

import java.util.Map;
import java.util.Set;

/** Who a permission decision is about: one platform user with roles, departments, groups and external identifiers. */
public record Subject(String userId, Set<String> roles, Set<String> departments, Set<String> groups,
                      Map<String, String> externalIds, String agentId) {

    public Subject {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        departments = departments == null ? Set.of() : Set.copyOf(departments);
        groups = groups == null ? Set.of() : Set.copyOf(groups);
        externalIds = externalIds == null ? Map.of() : Map.copyOf(externalIds);
    }

    public Subject(String userId, Set<String> roles, Set<String> departments) {
        this(userId, roles, departments, Set.of(), Map.of(), null);
    }
}
