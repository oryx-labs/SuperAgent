package com.superagent.core.knowledge;

import java.time.Instant;

/**
 * One person's authorisation for one external knowledge base. {@code credentialRef} is their key or OAuth access token
 * and {@code refreshRef} the OAuth refresh token (null for a key), both encrypted; {@code expiresAt} is when the
 * credential stops working (null: it doesn't expire).
 */
public record KnowledgeBaseAuth(
        String baseId,
        String owner,
        String status,
        String credentialRef,
        Instant authorizedAt,
        Instant expiresAt,
        String refreshRef) {

    public static final String OK = "ok";
    public static final String NEEDS_AUTH = "needs_auth";
    public static final String EXPIRED = "expired";
    public static final String REVOKED = "revoked";

    public KnowledgeBaseAuth(String baseId, String owner, String status, String credentialRef, Instant authorizedAt,
                             Instant expiresAt) {
        this(baseId, owner, status, credentialRef, authorizedAt, expiresAt, null);
    }
}
