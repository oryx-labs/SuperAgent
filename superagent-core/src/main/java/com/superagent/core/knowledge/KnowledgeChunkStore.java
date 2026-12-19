package com.superagent.core.knowledge;

import java.util.List;

/**
 * The built-in base's local index. {@code replaceSource} keeps one source whole (delete old chunks, write new ones);
 * {@code search} is the text path and {@code searchVector} the semantic one, both scoped to what the caller may see:
 * their own sources, their agent, or their project. Vectors are derived data: they can always be computed again from
 * the chunks.
 */
public interface KnowledgeChunkStore {

    void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks);

    void deleteSource(String baseId, String sourceType, String sourceId);

    /** One source's chunks as stored, in order; empty when it was never indexed (unchanged text then skips re-indexing). */
    default List<KnowledgeChunk> ofSource(String sourceType, String sourceId) {
        return List.of();
    }

    List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId, int limit);

    /** One chunk's embedding: the model that produced it, its dimension, and the vector itself. */
    record ChunkVector(String chunkId, String model, int dim, float[] vector) {
    }

    /** A chunk found by similarity, with its cosine similarity in [0, 1]. */
    record VectorHit(KnowledgeChunk chunk, double score) {
    }

    /** Stores or replaces the vectors of these chunks (one per chunk per model). */
    void saveVectors(List<ChunkVector> vectors);

    /**
     * The chunks closest to {@code query}, by cosine distance, among those without a vector yet for {@code model}
     * excluded. Only rows of this model and dimension are compared, so a model change never mixes vector spaces.
     */
    List<VectorHit> searchVector(float[] query, String model, int dim, String owner, String agentId, String projectId,
                                 int limit);

    /** Chunks of the current company that have no vector for {@code model} yet, for the backfill. */
    List<KnowledgeChunk> missingVectors(String model, int limit);

    /** Whether text search uses the 2-gram index (pg_bigm present); false means it still answers, just unindexed. */
    default boolean indexedTextSearch() {
        return false;
    }

    /** Source ids that have at least one chunk of this type. */
    default List<String> sources(String sourceType) {
        return List.of();
    }

    /** Chunks of the company and how many of them have a vector of {@code model}. */
    record VectorCoverage(long total, long embedded) {
    }

    default VectorCoverage coverage(String model) {
        return new VectorCoverage(0, 0);
    }
}
