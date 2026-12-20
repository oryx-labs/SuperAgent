package com.superagent.core.permission;

import java.time.Instant;

/**
 * A directory the company syncs external groups from (docs/superagent-permission.html §4.2): SCIM 2.0 or LDAP.
 * {@code configJson} holds the kind's non-secret settings (LDAP base DN, filters, attributes; SCIM allowPrivate);
 * {@code secretCipher} encrypts the SCIM bearer token or the LDAP bind password and is never returned in clear.
 */
public record PermissionGroupSource(String id, String companyId, String kind, boolean enabled, String endpoint,
                                    String configJson, String secretCipher, int syncMinutes, Instant lastSyncAt,
                                    String lastStatus, String lastError, String updatedBy, Instant updatedAt) {

    public static final String SCIM = "SCIM";
    public static final String LDAP = "LDAP";
    public static final int DEFAULT_SYNC_MINUTES = 60;
    public static final String OK = "ok";
    public static final String ERROR = "error";
}
