package com.superagent.core.permission;

import java.util.Map;

/**
 * One authorization question: can {@code subject} do {@code action} on {@code resource} in this context? The
 * subject's relation to the resource is not part of the question: the engine always looks it up itself through the
 * resource type's resolver, so a caller can never claim one.
 */
public record PermissionRequest(Subject subject, String action, ResourceRef resource, Map<String, Object> context) {

    public PermissionRequest {
        context = context == null ? Map.of() : Map.copyOf(context);
    }

    public PermissionRequest(Subject subject, String action, ResourceRef resource) {
        this(subject, action, resource, Map.of());
    }
}
