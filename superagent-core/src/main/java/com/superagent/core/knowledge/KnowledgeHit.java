package com.superagent.core.knowledge;

import java.time.Instant;
import java.util.List;

/**
 * One hit from a knowledge search. {@code base} is the knowledge base it came from ({@code builtin} for the
 * built-in one), {@code type} what kind of source inside it, and {@code ref} a stable reference back to it
 * ({@code file:abc#p3}, {@code feishu_doc:xyz}). The snippet is what the agent sees; the url opens the source.
 *
 * <p>Hits of one source are folded into one: its best match is the hit itself, and up to one more snippet of the
 * same source rides along in {@code more}. {@code sourceId} is the source's own id inside its base — a work file's
 * id for {@code file} hits — so a caller can open or read the whole source after the snippet.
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
        double score,
        String sourceId,
        List<Segment> more) {

    /** A further snippet of the same source than the hit's own. */
    public record Segment(String ref, String locator, String snippet) {
    }

    public KnowledgeHit {
        more = more == null ? List.of() : List.copyOf(more);
    }

    /** The shape before the source id and folded snippets, so older callers keep compiling. */
    public KnowledgeHit(String base, String baseName, String type, String ref, String title, String locator,
                        String snippet, String url, Instant updatedAt, double score) {
        this(base, baseName, type, ref, title, locator, snippet, url, updatedAt, score, null, List.of());
    }

    /** The same hit with further snippets of its source. */
    public KnowledgeHit withMore(List<Segment> segments) {
        return new KnowledgeHit(base, baseName, type, ref, title, locator, snippet, url, updatedAt, score, sourceId,
                segments);
    }
}
