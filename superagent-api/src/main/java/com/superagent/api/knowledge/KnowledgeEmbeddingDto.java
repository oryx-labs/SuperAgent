package com.superagent.api.knowledge;

import java.util.List;

/**
 * The company's embedding model for the built-in knowledge base's vectors. The endpoint and key are the company's
 * API Keys (OpenAI-compatible); only the model is chosen here.
 *
 * @param configured whether vectors are on: a model resolves and an API key is available
 * @param model the model vectors run on (the chosen one, else the default)
 * @param chosen the admin's pick; null when the default is used
 * @param defaultModel the default: the standard tier's recommended model; null when none can run
 * @param models the models the admin may choose from
 * @param textIndexed whether Chinese text search uses its 2-gram index (pg_bigm); false still answers, unindexed
 * @param chunks chunks in the built-in index
 * @param embedded how many of them have a vector for the current model (the rest wait for the backfill)
 */
public record KnowledgeEmbeddingDto(boolean configured, String model, String chosen, String defaultModel,
                                    List<String> models, boolean textIndexed, long chunks, long embedded) {

    /** A save: the chosen model; null or blank goes back to the default. */
    public record Set(String model) {
    }
}
