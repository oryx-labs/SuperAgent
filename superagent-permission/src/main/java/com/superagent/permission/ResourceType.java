package com.superagent.permission;

import java.util.List;
import java.util.Set;

/**
 * A kind of resource registered by its owning module: its actions, how a subject's relation to one is found, what it
 * allows by default when no explicit rule matches, and (when the set is small and fixed) its resource ids, so an
 * administrator can pick one when writing a rule.
 */
public record ResourceType(String type, Set<String> actions, Set<String> relations, RelationResolver relationResolver,
                           DefaultPolicy defaultPolicy, List<String> knownResources) {

    public ResourceType {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("resource type is required");
        }
        actions = actions == null ? Set.of() : Set.copyOf(actions);
        relations = relations == null ? Set.of() : Set.copyOf(relations);
        relationResolver = relationResolver == null ? RelationResolver.NONE : relationResolver;
        defaultPolicy = defaultPolicy == null ? DefaultPolicy.DENY : defaultPolicy;
        knownResources = knownResources == null ? List.of() : List.copyOf(knownResources);
    }

    public ResourceType(String type, Set<String> actions, Set<String> relations, RelationResolver relationResolver,
                        DefaultPolicy defaultPolicy) {
        this(type, actions, relations, relationResolver, defaultPolicy, List.of());
    }

    public ResourceType(String type, Set<String> actions, DefaultPolicy defaultPolicy) {
        this(type, actions, Set.of(), RelationResolver.NONE, defaultPolicy, List.of());
    }

    public ResourceType(String type, String... actions) {
        this(type, Set.of(actions), Set.of(), RelationResolver.NONE, DefaultPolicy.DENY, List.of());
    }
}
