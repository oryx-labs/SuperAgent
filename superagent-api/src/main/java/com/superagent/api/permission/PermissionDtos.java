package com.superagent.api.permission;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** The permission administration API (docs/superagent-permission.html). */
public final class PermissionDtos {

    private PermissionDtos() {
    }

    /** The company's permission source; no credential is ever returned, only whether one is set. */
    public record Provider(String mode, List<String> mappedIds, List<String> mappableIds, String updatedBy,
                           Instant updatedAt, String endpoint, String authType, boolean secretSet, long timeoutMs,
                           long cacheTtlMs, boolean allowPrivate, boolean localDeny, ExternalStatus status,
                           String preset, String tokenUrl, String clientId, String scope) {
    }

    /** How the company's permission system is doing on this node. */
    public record ExternalStatus(boolean open, int consecutiveFailures, String lastError, Instant lastErrorAt) {
    }

    /** A blank {@code secret} keeps the stored one (while the endpoint is unchanged). */
    public record ProviderUpdate(String mode, List<String> mappedIds, String endpoint, String authType, String secret,
                                 Long timeoutMs, Long cacheTtlMs, Boolean allowPrivate, Boolean localDeny,
                                 String preset, String tokenUrl, String clientId, String scope) {
        public ProviderUpdate(String mode, List<String> mappedIds, String endpoint, String authType, String secret,
                              Long timeoutMs, Long cacheTtlMs, Boolean allowPrivate, Boolean localDeny) {
            this(mode, mappedIds, endpoint, authType, secret, timeoutMs, cacheTtlMs, allowPrivate, localDeny, null,
                    null, null, null);
        }

        public ProviderUpdate(String mode, List<String> mappedIds, String endpoint, String authType, String secret,
                              Long timeoutMs, Long cacheTtlMs, Boolean allowPrivate, Boolean localDeny,
                              String preset) {
            this(mode, mappedIds, endpoint, authType, secret, timeoutMs, cacheTtlMs, allowPrivate, localDeny, preset,
                    null, null, null);
        }
    }

    public record TestResult(boolean allowed, String reason, List<String> obligations) {
    }

    public record ResourceType(String type, List<String> actions, List<String> relations, List<String> resources) {
    }

    public record Rule(String id, String resourceType, String action, String resourceId, String subjectType,
                       String subjectId, String subjectName, String effect, String createdBy, Instant createdAt,
                       Instant updatedAt, String condition) {
    }

    public record RuleInput(String resourceType, String action, String resourceId, String subjectType,
                            String subjectId, String effect, String condition) {
        public RuleInput(String resourceType, String action, String resourceId, String subjectType, String subjectId,
                         String effect) {
            this(resourceType, action, resourceId, subjectType, subjectId, effect, null);
        }
    }

    public record CheckRequest(String userId, String agentId, String resourceType, String resourceId, String action,
                               Map<String, Object> attributes) {
    }

    public record SubjectView(String userId, String agentId, List<String> roles, List<String> departments,
                              List<String> groups, List<String> externalIdKeys) {
    }

    public record CheckResult(boolean allowed, String reason, String source, String ruleId, SubjectView subject) {
    }

    /** A portable set of built-in rules for one company. */
    public record PolicyPack(int version, String exportedAt, List<RuleInput> rules) {
    }

    public record PolicyImport(int imported, int skipped) {
    }

    /** A directory the company syncs external groups from; no credential is ever returned. */
    public record GroupSource(String id, String kind, boolean enabled, String endpoint, String configJson,
                              boolean secretSet, int syncMinutes, String lastStatus, String lastError,
                              Instant lastSyncAt, String updatedBy, Instant updatedAt) {
    }

    /** A blank {@code secret} keeps the stored one while the kind and address stay the same. */
    public record GroupSourceInput(String kind, Boolean enabled, String endpoint, String configJson, String secret,
                                   Integer syncMinutes) {
    }

    /** A synced external group and how many people it has. */
    public record Group(String id, String source, String externalId, String name, int members, Instant syncedAt) {
    }

    public record GroupSync(int groups, int members, String status, String error) {
    }
}
