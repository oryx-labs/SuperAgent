package com.superagent.cost;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.routing.ModelCapability;
import com.superagent.core.settings.SystemSettingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The company's capability profiles, one per model, kept in the system settings like prices are. A profile is what the
 * company knows beyond price: how good a model is at each kind of work, what it can take, how much context it holds.
 * Unknown models have no profile, and no profile excludes nothing.
 */
@Service
public class ModelCapabilities {

    private static final Logger log = LoggerFactory.getLogger(ModelCapabilities.class);
    static final String PREFIX = "route.capability.";
    private final SystemSettingStore store;
    private final ObjectMapper json = new ObjectMapper();

    public ModelCapabilities(SystemSettingStore store) {
        this.store = store;
    }

    public Optional<ModelCapability> get(String model) {
        if (model == null || model.isBlank()) {
            return Optional.empty();
        }
        return decode(model.strip(), store.all().get(PREFIX + model.strip()));
    }

    public Map<String, ModelCapability> all() {
        Map<String, ModelCapability> out = new LinkedHashMap<>();
        store.all().forEach((key, value) -> {
            if (key.startsWith(PREFIX)) {
                decode(key.substring(PREFIX.length()), value).ifPresent(c -> out.put(c.model(), c));
            }
        });
        return out;
    }

    /**
     * Saves a profile, bumping its version. Rejects a tag or modality outside the fixed sets and a score outside 0..1:
     * a value that isn't understood is refused here rather than silently ignored when routing.
     */
    public ModelCapability update(String model, Map<String, Double> scores, List<String> modalities,
                                  Integer maxContextTokens, String note) {
        return update(model, scores, modalities, maxContextTokens, note, null, 1, null, null);
    }

    /** As above, also saying where the numbers came from, how sure the company is, and when to look again. */
    public ModelCapability update(String model, Map<String, Double> scores, List<String> modalities,
                                  Integer maxContextTokens, String note, String source, double confidence,
                                  String reviewedBy, Instant reviewDue) {
        String id = model == null ? "" : model.strip();
        if (id.isEmpty()) {
            throw new IllegalArgumentException("能力档案要给一个模型");
        }
        Map<String, Double> clean = new LinkedHashMap<>();
        if (scores != null) {
            for (var e : scores.entrySet()) {
                if (!ModelCapability.TAGS.contains(e.getKey())) {
                    throw new IllegalArgumentException("不支持的能力标签：" + e.getKey());
                }
                double v = e.getValue() == null ? 0 : e.getValue();
                if (v < 0 || v > 1) {
                    throw new IllegalArgumentException("能力分要在 0 到 1 之间：" + e.getKey() + " = " + v);
                }
                clean.put(e.getKey(), v);
            }
        }
        List<String> modes = modalities == null ? List.of() : modalities;
        for (String m : modes) {
            if (!ModelCapability.MODALITIES.contains(m)) {
                throw new IllegalArgumentException("不支持的模态：" + m);
            }
        }
        if (maxContextTokens != null && maxContextTokens <= 0) {
            throw new IllegalArgumentException("上下文长度要大于 0");
        }
        int version = get(id).map(c -> c.version() + 1).orElse(1);
        get(id).ifPresent(previous -> store.put(PREFIX + id + ".prev", encode(previous)));
        ModelCapability saved = new ModelCapability(id, clean, new java.util.LinkedHashSet<>(modes),
                maxContextTokens, note, version, Instant.now(), source, confidence, reviewedBy, reviewDue);
        store.put(PREFIX + id, encode(saved));
        return saved;
    }

    /** The profile before the last save, for undoing a change that turned out wrong; empty when there was none. */
    public Optional<ModelCapability> previous(String model) {
        return decode(model == null ? "" : model.strip(), store.all().get(PREFIX + (model == null ? "" : model.strip()) + ".prev"));
    }

    /** Puts back the profile before the last save (as a new version), or does nothing when there was none. */
    public Optional<ModelCapability> rollback(String model) {
        return previous(model).map(previous -> {
            int version = get(model).map(c -> c.version() + 1).orElse(previous.version() + 1);
            ModelCapability back = new ModelCapability(previous.model(), previous.scores(), previous.modalities(),
                    previous.maxContextTokens(), previous.note(), version, Instant.now(), "回滚", previous.confidence(),
                    previous.reviewedBy(), previous.reviewDue());
            store.put(PREFIX + back.model(), encode(back));
            store.put(PREFIX + back.model() + ".prev", null);
            return back;
        });
    }

    public void remove(String model) {
        store.put(PREFIX + model, null);
    }

    private String encode(ModelCapability c) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scores", c.scores());
        out.put("modalities", new ArrayList<>(c.modalities()));
        out.put("maxContext", c.maxContextTokens());
        out.put("note", c.note());
        out.put("version", c.version());
        out.put("updatedAt", c.updatedAt().toEpochMilli());
        out.put("source", c.source());
        out.put("confidence", c.confidence());
        out.put("reviewedBy", c.reviewedBy());
        out.put("reviewDue", c.reviewDue() == null ? null : c.reviewDue().toEpochMilli());
        try {
            return json.writeValueAsString(out);
        } catch (Exception e) {
            throw new IllegalStateException("能力档案保存失败：" + e.getMessage(), e);
        }
    }

    private Optional<ModelCapability> decode(String model, String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            var node = json.readTree(text);
            Map<String, Double> scores = new LinkedHashMap<>();
            node.path("scores").fields().forEachRemaining(e -> scores.put(e.getKey(), e.getValue().asDouble()));
            List<String> modalities = new ArrayList<>();
            node.path("modalities").forEach(n -> modalities.add(n.asText()));
            Integer maxContext = node.hasNonNull("maxContext") ? node.get("maxContext").asInt() : null;
            long at = node.path("updatedAt").asLong(0);
            long due = node.path("reviewDue").asLong(0);
            return Optional.of(new ModelCapability(model, scores, new java.util.LinkedHashSet<>(modalities), maxContext,
                    node.path("note").asText(""), node.path("version").asInt(1),
                    at <= 0 ? Instant.now() : Instant.ofEpochMilli(at),
                    node.path("source").asText("人工录入"), node.path("confidence").asDouble(1),
                    node.path("reviewedBy").isNull() ? null : node.path("reviewedBy").asText(""),
                    due <= 0 ? null : Instant.ofEpochMilli(due)));
        } catch (Exception e) {
            log.warn("skipping a malformed capability profile for {}: {}", model, e.getMessage());
            return Optional.empty();
        }
    }
}
