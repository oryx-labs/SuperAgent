package com.superagent.core.gateway;

import java.time.Instant;

/**
 * One person's internal gateway key ({@code company + user}): what the gateway knows them by. Only a hash is kept;
 * at most one key per person is active, older ones stay as rows for audit.
 */
public record GatewayUserKey(
        String id,
        String userId,
        String keyHash,
        Instant createdAt,
        Instant rotatedAt,
        Instant revokedAt,
        Instant lastUsedAt) {

    public boolean active() {
        return revokedAt == null;
    }

    /** The key was replaced by a new one: it stops working and is marked as rotated. */
    public GatewayUserKey rotated(Instant when) {
        return new GatewayUserKey(id, userId, keyHash, createdAt, when, when, lastUsedAt);
    }

    public GatewayUserKey revoked(Instant when) {
        return new GatewayUserKey(id, userId, keyHash, createdAt, rotatedAt, when, lastUsedAt);
    }

    public GatewayUserKey usedAt(Instant when) {
        return new GatewayUserKey(id, userId, keyHash, createdAt, rotatedAt, revokedAt, when);
    }
}
