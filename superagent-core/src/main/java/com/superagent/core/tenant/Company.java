package com.superagent.core.tenant;

import java.time.Instant;

/**
 * A company using the system: everything else belongs to exactly one. {@code dataKeyCipher} is the company's own
 * data key, encrypted with the master key (envelope encryption); null until one is made. The limits override the
 * configured defaults when set (null = the default; 0 = unlimited). {@code ownerUserId} is the company's one
 * super administrator (OWNER): an attribute of the company, not a role on the person, so it can neither be granted
 * nor lost by editing roles — only transferred.
 */
public record Company(
        String id,
        String name,
        boolean enabled,
        String dataKeyCipher,
        Integer maxUsers,
        Integer maxRunningTasks,
        Long monthlyTokens,
        String ownerUserId,
        Instant createdAt,
        Instant updatedAt) {

    /**
     * Not a real organization: the company context for platform-level checks that touch no company's data (the MCP
     * self-check) and for pages shown before sign-in. A company's id is its organization's English name.
     */
    public static final String DEFAULT_ID = "superagent";

    /** A company on the configured default limits, with no owner recorded (one made before owners existed). */
    public Company(String id, String name, boolean enabled, String dataKeyCipher, Integer maxUsers,
                   Integer maxRunningTasks, Long monthlyTokens, Instant createdAt, Instant updatedAt) {
        this(id, name, enabled, dataKeyCipher, maxUsers, maxRunningTasks, monthlyTokens, null, createdAt, updatedAt);
    }

    /** A company on the configured default limits. */
    public Company(String id, String name, boolean enabled, String dataKeyCipher, Instant createdAt, Instant updatedAt) {
        this(id, name, enabled, dataKeyCipher, null, null, null, null, createdAt, updatedAt);
    }

    public Company withDataKey(String cipher) {
        return new Company(id, name, enabled, cipher, maxUsers, maxRunningTasks, monthlyTokens, ownerUserId,
                createdAt, updatedAt);
    }

    /** The same company with {@code userId} as its owner; null clears it. */
    public Company withOwner(String userId) {
        return new Company(id, name, enabled, dataKeyCipher, maxUsers, maxRunningTasks, monthlyTokens, userId,
                createdAt, updatedAt);
    }
}
