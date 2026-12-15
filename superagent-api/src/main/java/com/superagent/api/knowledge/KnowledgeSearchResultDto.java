package com.superagent.api.knowledge;

import java.time.Instant;
import java.util.List;

/** What one search returned, the bases it queried, and the bases that could not be queried (and why). */
public record KnowledgeSearchResultDto(List<Hit> hits, List<String> bases, List<Unavailable> unavailable) {

    public record Hit(String base, String baseName, String type, String ref, String title, String locator,
                      String snippet, String url, Instant updatedAt, double score) {
    }

    public record Unavailable(String base, String reason) {
    }
}
