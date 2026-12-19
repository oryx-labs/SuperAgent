package com.superagent.api.gateway;

import java.time.Instant;
import java.util.List;

/** Internal gateway keys ({@code company + user}) on the admin settings API. */
public final class GatewayKeysDtos {

    private GatewayKeysDtos() {
    }

    /** One person's active key as an administrator sees it: never the secret. {@code userName} is null when the user is gone. */
    public record KeyView(String userId, String userName, String keyId, Instant createdAt, Instant lastUsedAt) {
    }

    public record ListView(List<KeyView> active) {
    }

    /** The plaintext is the only time the key is shown; the gateway keeps only its hash. */
    public record Issued(String userId, String userName, String keyId, String plaintext, Instant createdAt) {
    }
}
