package com.superagent.core.routing;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a company knows about a model beyond its price: how good it is at each kind of work ({@code scores}, 0..1, only
 * for the tags it was rated on), the modalities it takes, and its context window. An unknown model is not a bad one:
 * a missing entry excludes nothing. Kept per company.
 */
public record ModelCapability(
        String model,
        Map<String, Double> scores,
        Set<String> modalities,
        Integer maxContextTokens,
        String note,
        int version,
        Instant updatedAt,
        /** Where the numbers came from: a person, a proposal from task outcomes, a release re-check… */
        String source,
        /** How much to trust them, 0..1; lower means worth re-checking sooner. */
        double confidence,
        /** Who last confirmed the profile. */
        String reviewedBy,
        /** When it should be looked at again; past means it is due. */
        Instant reviewDue) {

    /** The tags a profile may rate; a value outside this set is rejected rather than stored. */
    public static final List<String> TAGS = List.of("coding", "writing", "reasoning", "chinese", "speed", "tools");
    /** The modalities a model can take; text is the default everything must have. */
    public static final List<String> MODALITIES = List.of("text", "vision", "audio", "video");

    public ModelCapability {
        scores = scores == null ? Map.of() : Map.copyOf(scores);
        modalities = modalities == null || modalities.isEmpty() ? Set.of("text") : Set.copyOf(modalities);
        note = note == null ? "" : note.strip();
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
        source = source == null || source.isBlank() ? "人工录入" : source.strip();
        confidence = Math.max(0, Math.min(1, confidence));
    }

    /** The profile before review metadata existed. */
    public ModelCapability(String model, Map<String, Double> scores, Set<String> modalities, Integer maxContextTokens,
                            String note, int version, Instant updatedAt) {
        this(model, scores, modalities, maxContextTokens, note, version, updatedAt, "人工录入", 1, null, null);
    }

    /** Whether the profile is due for a look: its review date has passed. */
    public boolean overdue() {
        return reviewDue != null && reviewDue.isBefore(Instant.now());
    }
}
