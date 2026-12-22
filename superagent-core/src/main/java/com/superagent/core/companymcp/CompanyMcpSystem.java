package com.superagent.core.companymcp;

import java.time.Instant;

/**
 * One internal system exposed to agents through the company's built-in MCP (docs/superagent-company-mcp.html):
 * where it lives, how the platform authenticates to it and the non-secret network settings. {@code configJson}
 * holds: headerName / queryParam (API key placement), timeoutMs, maxResultBytes, allowPrivate, hostWhitelist,
 * identityPassthrough, identitySecretCipher, headers. {@code credentialCipher} encrypts the company credential.
 */
public record CompanyMcpSystem(String id, String name, String description, String category, String baseUrl,
                               String authMethod, String credentialCipher, String configJson, boolean enabled,
                               String createdBy, String updatedBy, Instant createdAt, Instant updatedAt) {

    public static final String AUTH_NONE = "NONE";
    public static final String AUTH_BEARER = "BEARER";
    public static final String AUTH_API_KEY_HEADER = "API_KEY_HEADER";
    public static final String AUTH_API_KEY_QUERY = "API_KEY_QUERY";
    public static final String AUTH_BASIC = "BASIC";
    /** Each employee authorizes with their own token in Connectors; a call uses the initiator's token. */
    public static final String AUTH_PERSONAL_TOKEN = "PERSONAL_TOKEN";
    /** Reads use the company credential, writes and destructive calls require the initiator's own token. */
    public static final String AUTH_SHARED_AND_PERSONAL = "SHARED_AND_PERSONAL";
    /**
     * Each employee signs in to the system with OAuth in Connectors (the app is configured in {@code configJson}'s
     * {@code oauth}); a call uses the initiator's access token, renewed with their refresh token when needed.
     */
    public static final String AUTH_OAUTH = "OAUTH";

    /** Whether the method takes a per-employee credential (set or removed in Connectors, by the employee). */
    public static boolean personal(String authMethod) {
        return AUTH_PERSONAL_TOKEN.equals(authMethod) || AUTH_SHARED_AND_PERSONAL.equals(authMethod)
                || AUTH_OAUTH.equals(authMethod);
    }
}
