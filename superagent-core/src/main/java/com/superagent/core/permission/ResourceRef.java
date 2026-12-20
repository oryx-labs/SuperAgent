package com.superagent.core.permission;

import java.util.Map;

/** The thing an action is about, as its owning module describes it. Attributes are type-specific. */
public record ResourceRef(String type, String id, Map<String, Object> attributes) {

    public ResourceRef {
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    public ResourceRef(String type, String id) {
        this(type, id, Map.of());
    }
}
