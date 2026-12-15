package com.superagent.core.knowledge;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

/**
 * What modules push when their content changes, so the built-in knowledge base can index it. A module without the
 * knowledge module gets a no-op: the platform keeps working, just without content search over that source.
 */
public interface KnowledgeIndex {

    /** One item of a source that is indexed item by item (a memory fact), with where it sits (its category). */
    record Piece(String locator, String text) {
    }

    void changed(String sourceType, String sourceId, String title, String text, String owner, String agentId,
                 String projectId, Instant sourceUpdatedAt);

    /**
     * A source made of separate items: each piece is its own chunk, so a hit is one fact, not a slice of several.
     * Replaces the whole source; no pieces removes it.
     */
    default void changedPieces(String sourceType, String sourceId, String title, List<Piece> pieces, String owner,
                               String agentId, String projectId, Instant sourceUpdatedAt) {
        changed(sourceType, sourceId, title, pieces.stream().map(Piece::text).collect(Collectors.joining("\n")),
                owner, agentId, projectId, sourceUpdatedAt);
    }

    void removed(String sourceType, String sourceId);
}
