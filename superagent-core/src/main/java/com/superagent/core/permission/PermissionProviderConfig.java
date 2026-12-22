package com.superagent.core.permission;

import java.time.Instant;

/**
 * How one company's permission decisions are made: {@code BUILTIN} (the platform's rule engine) or {@code EXTERNAL}
 * (the company's own PDP, called over HTTP). {@code secretCipher} encrypts the PDP credential; it is never returned
 * in clear. {@code subjectMappingJson} lists which external identifiers are sent to the PDP. {@code localDeny}, in
 * external mode only, also refuses what the company's built-in deny rules refuse (the PDP still decides allows).
 * {@code preset} picks the protocol spoken to the PDP: {@code STANDARD} (the platform's JSON contract), {@code OPA}
 * (the Data API: {@code {"input": …}} / {@code {"result": …}}), {@code OPENFGA} (a {@code /check} URL) or
 * {@code CEDAR} (an {@code is_authorized} service). For {@code AUTH_TYPE OAUTH2} the client secret is in
 * {@code secretCipher} and {@code tokenUrl}, {@code clientId} and {@code scope} complete the token request.
 */
public record PermissionProviderConfig(String companyId, String mode, String endpoint, String authType,
                                       String secretCipher, long timeoutMs, long cacheTtlMs, boolean allowPrivate,
                                       boolean localDeny, String subjectMappingJson, String updatedBy,
                                       Instant updatedAt, String preset, String tokenUrl, String clientId,
                                       String scope) {

    public static final String BUILTIN = "BUILTIN";
    public static final String EXTERNAL = "EXTERNAL";

    public static final String PRESET_STANDARD = "STANDARD";
    public static final String PRESET_OPA = "OPA";
    public static final String PRESET_OPENFGA = "OPENFGA";
    public static final String PRESET_CEDAR = "CEDAR";

    public static final long DEFAULT_TIMEOUT_MS = 2000;
    public static final long DEFAULT_CACHE_TTL_MS = 30000;

    public PermissionProviderConfig(String companyId, String mode, String endpoint, String authType,
                                    String secretCipher, long timeoutMs, long cacheTtlMs, boolean allowPrivate,
                                    boolean localDeny, String subjectMappingJson, String updatedBy,
                                    Instant updatedAt, String preset) {
        this(companyId, mode, endpoint, authType, secretCipher, timeoutMs, cacheTtlMs, allowPrivate, localDeny,
                subjectMappingJson, updatedBy, updatedAt, preset, null, null, null);
    }

    public PermissionProviderConfig(String companyId, String mode, String endpoint, String authType,
                                    String secretCipher, long timeoutMs, long cacheTtlMs, boolean allowPrivate,
                                    boolean localDeny, String subjectMappingJson, String updatedBy,
                                    Instant updatedAt) {
        this(companyId, mode, endpoint, authType, secretCipher, timeoutMs, cacheTtlMs, allowPrivate, localDeny,
                subjectMappingJson, updatedBy, updatedAt, PRESET_STANDARD, null, null, null);
    }

    public PermissionProviderConfig(String companyId, String mode, String endpoint, String authType,
                                    String secretCipher, long timeoutMs, long cacheTtlMs, boolean allowPrivate,
                                    String subjectMappingJson, String updatedBy, Instant updatedAt) {
        this(companyId, mode, endpoint, authType, secretCipher, timeoutMs, cacheTtlMs, allowPrivate, false,
                subjectMappingJson, updatedBy, updatedAt, PRESET_STANDARD);
    }

    public static PermissionProviderConfig builtin(String companyId) {
        return new PermissionProviderConfig(companyId, BUILTIN, null, "NONE", null, DEFAULT_TIMEOUT_MS,
                DEFAULT_CACHE_TTL_MS, false, false, null, null, Instant.now(), PRESET_STANDARD, null, null, null);
    }

    public String presetOrDefault() {
        return preset == null || preset.isBlank() ? PRESET_STANDARD : preset;
    }

    public boolean external() {
        return EXTERNAL.equalsIgnoreCase(mode);
    }
}
