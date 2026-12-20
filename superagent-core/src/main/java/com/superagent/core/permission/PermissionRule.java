package com.superagent.core.permission;

import java.time.Instant;

/**
 * One built-in authorization rule: a subject (all / role / department / group / user / agent) may or may not do
 * {@code action} on a resource. A deny always wins over an allow; a resource or action of {@code *} matches any.
 * {@code condition}, when set, is a JSON object of expected context / resource attribute values that must all match.
 */
public record PermissionRule(String id, String companyId, String resourceType, String action, String resourceId,
                             String subjectType, String subjectId, String effect, String createdBy,
                             Instant createdAt, Instant updatedAt, String condition) {

    public PermissionRule(String id, String companyId, String resourceType, String action, String resourceId,
                          String subjectType, String subjectId, String effect, String createdBy,
                          Instant createdAt, Instant updatedAt) {
        this(id, companyId, resourceType, action, resourceId, subjectType, subjectId, effect, createdBy,
                createdAt, updatedAt, null);
    }

    public static final String ALLOW = "allow";
    public static final String DENY = "deny";

    public static final String ANY_ACTION = "*";
    public static final String ANY_RESOURCE = "*";

    public static final String SUBJECT_ALL = "ALL";
    public static final String SUBJECT_ROLE = "ROLE";
    public static final String SUBJECT_DEPARTMENT = "DEPARTMENT";
    public static final String SUBJECT_GROUP = "GROUP";
    public static final String SUBJECT_USER = "USER";
    public static final String SUBJECT_AGENT = "AGENT";
}
