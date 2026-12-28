package com.superagent.core.apikey;

import java.time.Instant;

/**
 * One company API key: a single secret that may serve two endpoints — an OpenAI-compatible base URL and an
 * Anthropic-compatible one. The CLIs a company runs are pointed at these; runs pick a CLI by the model's vendor and
 * inject the key with the matching protocol.
 *
 * <p>A key may instead be dedicated to one CLI that speaks its own protocol ({@code cliTarget}, e.g.
 * {@code "codebuddy"}): then {@code codebuddyBaseUrl} carries its base URL and the generic endpoints are unused.
 *
 * <p>{@code status}: unknown | ok | error. The key is encrypted at rest ({@code keyCipher}); nothing outside the
 * provider layer decrypts it.
 */
public record ApiKey(
        String id,
        String name,
        String openaiBaseUrl,
        String anthropicBaseUrl,
        String keyCipher,
        boolean anthropicBearer,
        boolean enabled,
        int priority,
        String status,
        String lastError,
        Instant checkedAt,
        Instant createdAt,
        Instant updatedAt,
        String cliTarget,
        String codebuddyBaseUrl) {

    public static final String UNKNOWN = "unknown";
    public static final String OK = "ok";
    public static final String ERROR = "error";
    /** A key dedicated to CodeBuddy Code (Tencent); injected as CODEBUDDY_API_KEY / CODEBUDDY_BASE_URL. */
    public static final String CLI_CODEBUDDY = "codebuddy";

    /** Generic pool key (OpenAI/Anthropic CLIs); kept so existing callers need no change. */
    public ApiKey(String id, String name, String openaiBaseUrl, String anthropicBaseUrl, String keyCipher,
                  boolean anthropicBearer, boolean enabled, int priority, String status, String lastError,
                  Instant checkedAt, Instant createdAt, Instant updatedAt) {
        this(id, name, openaiBaseUrl, anthropicBaseUrl, keyCipher, anthropicBearer, enabled, priority, status,
                lastError, checkedAt, createdAt, updatedAt, null, null);
    }

    public boolean isCodeBuddy() {
        return CLI_CODEBUDDY.equals(cliTarget);
    }

    public ApiKey withEnabled(boolean on) {
        return new ApiKey(id, name, openaiBaseUrl, anthropicBaseUrl, keyCipher, anthropicBearer, on, priority,
                status, lastError, checkedAt, createdAt, Instant.now(), cliTarget, codebuddyBaseUrl);
    }

    public ApiKey withPriority(int next) {
        return new ApiKey(id, name, openaiBaseUrl, anthropicBaseUrl, keyCipher, anthropicBearer, enabled, next,
                status, lastError, checkedAt, createdAt, Instant.now(), cliTarget, codebuddyBaseUrl);
    }

    public ApiKey withStatus(String newStatus, String error, Instant at) {
        return new ApiKey(id, name, openaiBaseUrl, anthropicBaseUrl, keyCipher, anthropicBearer, enabled, priority,
                newStatus, error, at, createdAt, Instant.now(), cliTarget, codebuddyBaseUrl);
    }
}
