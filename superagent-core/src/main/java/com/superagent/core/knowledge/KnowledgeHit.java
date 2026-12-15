package com.superagent.core.knowledge;

import java.time.Instant;

/**
 * One hit from a knowledge search. {@code base} is the knowledge base it came from ({@code builtin} for the
 * built-in one), {@code type} what kind of source inside it, and {@code ref} a stable reference back to it
 * ({@code file:abc#p3}, {@code feishu_doc:xyz}). The snippet is what the agent sees; the url opens the source.
 */
public record KnowledgeHit(
        String base,
        String baseName,
        String type,
        String ref,
        String title,
        String locator,
        String snippet,
        String url,
        Instant updatedAt,
        double score) {
}
