package com.superagent.core.token;

import java.time.Instant;
import java.util.List;

/**
 * A long-lived credential for programmatic access, stored only as a hash. It is bound to the company and its user,
 * carries the scopes it may use, and can expire and be revoked; nothing ever reads the secret back.
 */
public record ApiToken(
        String id,
        String tokenHash,
        String type,
        String userId,
        String agentId,
        List<String> scopes,
        Instant createdAt,
        String createdBy,
        Instant expiresAt,
        Instant lastUsedAt,
        Instant revokedAt) {

    public static final String PERSONAL = "personal";

    public boolean active(Instant now) {
        return revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }

    public ApiToken revoked(Instant when) {
        return new ApiToken(id, tokenHash, type, userId, agentId, scopes, createdAt, createdBy, expiresAt,
                lastUsedAt, when);
    }

    public ApiToken usedAt(Instant when) {
        return new ApiToken(id, tokenHash, type, userId, agentId, scopes, createdAt, createdBy, expiresAt, when,
                revokedAt);
    }
}
