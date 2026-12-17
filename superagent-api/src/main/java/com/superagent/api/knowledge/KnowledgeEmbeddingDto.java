package com.superagent.api.knowledge;

/**
 * The company's embedding model for the built-in knowledge base's vectors; the key is never returned.
 *
 * @param configured whether vectors are on: a url, a model and a dimension are saved
 * @param textIndexed whether Chinese text search uses its 2-gram index (pg_bigm); false still answers, unindexed
 */
public record KnowledgeEmbeddingDto(boolean configured, String url, String model, Integer dim, boolean textIndexed) {

    /**
     * A save: null keeps the saved value, a blank url / model or a dimension of 0 turns vectors off.
     *
     * @param key the API key, encrypted before it is stored; blank keeps the saved one
     */
    public record Set(String url, String model, Integer dim, String key) {
    }
}
