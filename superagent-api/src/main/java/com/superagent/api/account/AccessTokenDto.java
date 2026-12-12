package com.superagent.api.account;

import java.time.Instant;
import java.util.List;

/** A token as its owner sees it: never the secret, only what it is and when it was last used. */
public record AccessTokenDto(
        String id,
        String type,
        List<String> scopes,
        Instant createdAt,
        Instant expiresAt,
        Instant lastUsedAt,
        Instant revokedAt) {
}
