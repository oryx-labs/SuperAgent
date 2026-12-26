package com.superagent.api.apitoken;

import java.time.Instant;

/** Open API tokens: the admin list, issuing one (plaintext shown once), and the bound user's identity. */
public final class ApiTokenDto {

    private ApiTokenDto() {
    }

    /** One token as listed for administrators; the plaintext is never part of it. */
    public record View(
            String id,
            String name,
            String prefix,
            String userId,
            String userName,
            String status,
            Instant createdAt,
            Instant lastUsedAt,
            Instant expiresAt,
            Instant revokedAt) {
    }

    /** A new token: {@code plaintext} is the only time the secret is ever sent; only its hash is stored. */
    public record Created(View token, String plaintext) {
    }

    public record CreateRequest(String name, String userId, Instant expiresAt) {
    }
}
