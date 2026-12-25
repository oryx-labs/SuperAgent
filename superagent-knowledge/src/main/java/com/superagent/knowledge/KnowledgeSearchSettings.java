package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.settings.SystemSettingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Company-wide limits for knowledge search: when vectors are worth paying for, how many hits one search may return,
 * how long a snippet may be, and how many searches one agent turn may make. Saved bounded, so a typo cannot remove
 * the limits altogether.
 */
@Component
public class KnowledgeSearchSettings {

    /** Stored as one JSON object per company. */
    static final String KEY = "knowledge.search";
    public static final String AUTO = "auto", ALWAYS = "always", OFF = "off";
    public static final Settings DEFAULTS = new Settings(AUTO, 8, 300, 10, false);

    /**
     * {@code vectorMode}: {@code auto} keyword first and vectors only if text is short of {@code limit}; {@code always};
     * {@code off}. {@code rerank}: ask the company's model to reorder the merged hits by relevance.
     */
    public record Settings(String vectorMode, int maxHits, int snippetChars, int maxPerRound, boolean rerank) {
        public Settings(String vectorMode, int maxHits, int snippetChars, int maxPerRound) {
            this(vectorMode, maxHits, snippetChars, maxPerRound, false);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSearchSettings.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SystemSettingStore settings;

    public KnowledgeSearchSettings(SystemSettingStore settings) {
        this.settings = settings;
    }

    public Settings current() {
        String raw = settings.all().get(KEY);
        if (raw == null || raw.isBlank()) {
            return DEFAULTS;
        }
        try {
            JsonNode node = JSON.readTree(raw);
            return new Settings(vectorMode(node.path("vectorMode").asText(DEFAULTS.vectorMode())),
                    clamp(node.path("maxHits").asInt(DEFAULTS.maxHits()), 1, 50),
                    clamp(node.path("snippetChars").asInt(DEFAULTS.snippetChars()), 80, 4000),
                    clamp(node.path("maxPerRound").asInt(DEFAULTS.maxPerRound()), 1, 100),
                    node.path("rerank").asBoolean(DEFAULTS.rerank()));
        } catch (Exception e) {
            log.warn("knowledge search setting is not valid JSON, defaults apply: {}", e.getMessage());
            return DEFAULTS;
        }
    }

    /** Saves the given values, each clamped into its usable range; an unknown vector mode falls back to auto. */
    public Settings save(Settings requested) {
        Settings want = requested == null ? DEFAULTS : requested;
        Settings next = new Settings(vectorMode(want.vectorMode()), clamp(want.maxHits(), 1, 50),
                clamp(want.snippetChars(), 80, 4000), clamp(want.maxPerRound(), 1, 100), want.rerank());
        try {
            ObjectNode out = JSON.createObjectNode();
            out.put("vectorMode", next.vectorMode());
            out.put("maxHits", next.maxHits());
            out.put("snippetChars", next.snippetChars());
            out.put("maxPerRound", next.maxPerRound());
            out.put("rerank", next.rerank());
            settings.put(KEY, JSON.writeValueAsString(out));
        } catch (Exception e) {
            throw new IllegalStateException("cannot save the knowledge search setting", e);
        }
        return next;
    }

    static String vectorMode(String mode) {
        if (ALWAYS.equals(mode) || OFF.equals(mode) || AUTO.equals(mode)) {
            return mode;
        }
        return AUTO;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
