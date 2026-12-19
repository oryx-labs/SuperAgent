package com.superagent.api.knowledge;

import java.time.Instant;
import java.util.List;

/** What one search returned, the bases it queried, and the bases that could not be queried (and why). */
public record KnowledgeSearchResultDto(List<Hit> hits, List<String> bases, List<Unavailable> unavailable) {

    public record Hit(String base, String baseName, String type, String ref, String title, String locator,
                      String snippet, String url, Instant updatedAt, double score, String sourceId,
                      List<Segment> more) {

        /** A further snippet of the same source folded into this hit. */
        public record Segment(String ref, String locator, String snippet) {
        }

        /** The shape before the source id and folded snippets, so older callers keep compiling. */
        public Hit(String base, String baseName, String type, String ref, String title, String locator,
                   String snippet, String url, Instant updatedAt, double score) {
            this(base, baseName, type, ref, title, locator, snippet, url, updatedAt, score, null, List.of());
        }
    }

    public record Unavailable(String base, String reason) {
    }
}
