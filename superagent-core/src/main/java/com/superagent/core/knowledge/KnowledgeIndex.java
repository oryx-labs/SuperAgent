package com.superagent.core.knowledge;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    /** As {@link #changed}, saying whether the indexed text came from the content or only the title (nothing readable). */
    default void changed(String sourceType, String sourceId, String title, String text, String owner, String agentId,
                         String projectId, Instant sourceUpdatedAt, boolean fromContent) {
        changed(sourceType, sourceId, title, text, owner, agentId, projectId, sourceUpdatedAt);
    }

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

    /** Indexing failed before anything was written: recorded for the source's page; old chunks stay until a retry. */
    default void failed(String sourceType, String sourceId, String error) {
    }

    /** Where a source stands, when the module keeps states. */
    default Optional<KnowledgeSourceState> state(String sourceType, String sourceId) {
        return Optional.empty();
    }

    /** The states of these sources, by source id; ids without one are absent. */
    default Map<String, KnowledgeSourceState> states(String sourceType, Collection<String> sourceIds) {
        return Map.of();
    }

    /** Sources of this type that have chunks in the built-in index (for reconciling against their module). */
    default Set<String> indexedSources(String sourceType) {
        return Set.of();
    }
}
