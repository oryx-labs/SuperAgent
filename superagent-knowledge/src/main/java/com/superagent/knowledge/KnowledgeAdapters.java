package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeBase;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The code adapters installed (contributed by modules), and which one a base uses ({@code "adapter"} in its config). */
@Component
public class KnowledgeAdapters {

    private static final ObjectMapper JSON = new ObjectMapper();
    static final String KEY = "adapter";

    private final Map<String, KnowledgeAdapter> byType = new LinkedHashMap<>();

    @Autowired
    public KnowledgeAdapters(ObjectProvider<KnowledgeAdapter> adapters) {
        this(adapters.orderedStream().toList());
    }

    public KnowledgeAdapters(List<KnowledgeAdapter> adapters) {
        adapters.forEach(a -> byType.put(a.type(), a));
    }

    public List<KnowledgeAdapter> all() {
        return List.copyOf(byType.values());
    }

    public Optional<KnowledgeAdapter> find(String type) {
        return Optional.ofNullable(type == null ? null : byType.get(type));
    }

    /** The adapter a base names; empty for a base that isn't an adapter, or names one no longer installed. */
    public Optional<KnowledgeAdapter> of(KnowledgeBase base) {
        return find(typeOf(base.config()));
    }

    static String typeOf(String config) {
        if (config == null || config.isBlank()) {
            return null;
        }
        try {
            String type = JSON.readTree(config).path(KEY).asText("");
            return type.isBlank() ? null : type;
        } catch (IOException e) {
            return null;
        }
    }

    /** {@code config} with the adapter type set (the rest kept). */
    static String withType(String config, String type) {
        ObjectNode root;
        try {
            JsonNode node = config == null || config.isBlank() ? null : JSON.readTree(config);
            root = node != null && node.isObject() ? (ObjectNode) node : JSON.createObjectNode();
        } catch (IOException e) {
            throw new IllegalArgumentException("高级设置必须是 JSON 对象");
        }
        root.put(KEY, type);
        return root.toString();
    }
}
