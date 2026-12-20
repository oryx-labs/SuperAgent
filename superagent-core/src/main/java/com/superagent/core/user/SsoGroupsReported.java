package com.superagent.core.user;

import java.util.List;

/**
 * At a sign-in the identity provider vouched for the person's groups / roles (an OIDC {@code groups} or {@code roles}
 * claim). {@code groups} is everything that provider says now; a provider that says nothing about groups publishes
 * nothing, so what it said before stays.
 */
public record SsoGroupsReported(String companyId, String userId, String provider, List<String> groups) {

    public SsoGroupsReported {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }
}
