package com.superagent.core.apitoken;

import java.time.Instant;

/**
 * An open API token of a company: a long-lived credential an external caller presents instead of a session
 * cookie, acting as the user it is bound to. Only the SHA-256 hash of the plaintext is kept; the short prefix is
 * stored so the admin list can tell tokens apart without ever showing the secret again.
 */
public record ApiToken(
        String id,
        String companyId,
        String name,
        String tokenHash,
        String prefix,
        String userId,
        String createdBy,
        Instant createdAt,
        Instant expiresAt,
        Instant revokedAt,
        Instant lastUsedAt) {

    public enum Status { ACTIVE, EXPIRED, REVOKED }

    public boolean revoked() {
        return revokedAt != null;
    }

    public boolean expired(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    public boolean active(Instant now) {
        return !revoked() && !expired(now);
    }

    public Status status(Instant now) {
        if (revoked()) {
            return Status.REVOKED;
        }
        return expired(now) ? Status.EXPIRED : Status.ACTIVE;
    }

    public ApiToken revoked(Instant at) {
        return new ApiToken(id, companyId, name, tokenHash, prefix, userId, createdBy, createdAt, expiresAt, at,
                lastUsedAt);
    }

    public ApiToken usedAt(Instant at) {
        return new ApiToken(id, companyId, name, tokenHash, prefix, userId, createdBy, createdAt, expiresAt, revokedAt,
                at);
    }
}
