package com.superagent.core.permission;

import java.time.Instant;

/** An external group / business role synced into a company (for example from OIDC groups claims or SCIM). */
public record PermissionGroup(String id, String companyId, String source, String externalId, String name,
                              Instant syncedAt) {
}
