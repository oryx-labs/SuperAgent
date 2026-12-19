package com.superagent.media;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.settings.SystemSettingStore;
import org.springframework.stereotype.Component;

/**
 * Company settings for transcription: whether channel voice messages are transcribed on arrival (off by default —
 * transcribe on demand, e.g. when an agent asks), whether audio and video files are transcribed when the built-in
 * knowledge base indexes them (off by default: it costs per minute), and the longest audio one transcription
 * accepts, in minutes.
 */
@Component
public class MediaSettings {

    static final String KEY = "media.transcribe";
    public static final Settings DEFAULTS = new Settings(false, 60, false);

    public record Settings(boolean autoChannel, int maxMinutes, boolean indexFiles) {

        /** Before the index switch existed: indexing off. */
        public Settings(boolean autoChannel, int maxMinutes) {
            this(autoChannel, maxMinutes, false);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private final SystemSettingStore settings;

    public MediaSettings(SystemSettingStore settings) {
        this.settings = settings;
    }

    public Settings current() {
        String raw = settings.all().get(KEY);
        if (raw == null || raw.isBlank()) {
            return DEFAULTS;
        }
        try {
            JsonNode node = JSON.readTree(raw);
            return new Settings(node.path("autoChannel").asBoolean(DEFAULTS.autoChannel()),
                    clamp(node.path("maxMinutes").asInt(DEFAULTS.maxMinutes()), 1, 600),
                    node.path("indexFiles").asBoolean(DEFAULTS.indexFiles()));
        } catch (Exception e) {
            return DEFAULTS;
        }
    }

    public Settings save(Settings requested) {
        Settings want = requested == null ? DEFAULTS : requested;
        Settings next = new Settings(want.autoChannel(), clamp(want.maxMinutes(), 1, 600), want.indexFiles());
        try {
            ObjectNode out = JSON.createObjectNode();
            out.put("autoChannel", next.autoChannel());
            out.put("maxMinutes", next.maxMinutes());
            out.put("indexFiles", next.indexFiles());
            settings.put(KEY, JSON.writeValueAsString(out));
        } catch (Exception e) {
            throw new IllegalStateException("cannot save the media setting", e);
        }
        return next;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
