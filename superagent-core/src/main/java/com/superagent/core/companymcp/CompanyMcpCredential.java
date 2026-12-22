package com.superagent.core.companymcp;

import java.time.Instant;

/**
 * An employee's own credential for a company MCP system that acts as the person (personal token or OAuth; the
 * system's {@code authMethod} is {@code PERSONAL_TOKEN}, {@code SHARED_AND_PERSONAL} or {@code OAUTH}).
 * {@code secretCipher} (the token / access token) and {@code refreshCipher} (OAuth refresh token) are encrypted with
 * {@link com.superagent.core.security.SecretCipher} and never returned by any API; {@code owner} is the employee
 * and only they can set or remove it. {@code expiresAt}: when an OAuth access token expires (null for a personal
 * token, which doesn't).
 */
public record CompanyMcpCredential(String systemId, String owner, String secretCipher, String accountLabel,
                                   Instant updatedAt, String refreshCipher, Instant expiresAt) {

    /** The shape before OAuth credentials kept a refresh token and expiry. */
    public CompanyMcpCredential(String systemId, String owner, String secretCipher, String accountLabel,
                                Instant updatedAt) {
        this(systemId, owner, secretCipher, accountLabel, updatedAt, null, null);
    }
}
