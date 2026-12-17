package com.superagent.api.provider;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * What the company knows about a model beyond its price: a score (0..1) per capability tag it was rated on, the
 * modalities it takes, its context window and a note. A model without a profile is unknown, not bad: it is never
 * excluded on ability.
 */
public record ModelCapabilityDto(String model, Map<String, Double> scores, List<String> modalities,
                                 Integer maxContextTokens, String note, int version, Instant updatedAt,
                                 String source, double confidence, String reviewedBy, Instant reviewDue,
                                 boolean overdue) {

    /** The tags a profile may rate and the modalities it may list, so the page offers only those. */
    public record Tags(List<String> tags, List<String> modalities) {
    }

    /** A save; null scores / modalities / maxContext clears those parts, null note clears the note. */
    public record Update(Map<String, Double> scores, List<String> modalities, Integer maxContextTokens, String note) {
    }
}
