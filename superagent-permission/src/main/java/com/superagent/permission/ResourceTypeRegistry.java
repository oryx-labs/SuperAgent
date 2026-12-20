package com.superagent.permission;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Every resource type modules registered; unknown types are denied. */
@Component
public class ResourceTypeRegistry {

    private final Map<String, ResourceType> byType = new ConcurrentHashMap<>();

    public ResourceTypeRegistry() {
    }

    /** Types modules publish as beans; none yet is fine (modules may also {@link #register} at start-up). */
    @Autowired
    public ResourceTypeRegistry(ObjectProvider<ResourceType> types) {
        types.orderedStream().forEach(this::register);
    }

    public void register(ResourceType type) {
        byType.put(type.type(), type);
    }

    public Optional<ResourceType> find(String type) {
        return type == null ? Optional.empty() : Optional.ofNullable(byType.get(type));
    }

    public Collection<ResourceType> all() {
        return List.copyOf(byType.values());
    }
}
