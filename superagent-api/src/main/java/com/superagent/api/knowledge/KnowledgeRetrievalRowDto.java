package com.superagent.api.knowledge;

/**
 * One day of knowledge searching: how many searches ran, how many of them found anything ({@code hitRate}), how many
 * hits came back, and what the query embeddings cost. Cost and recall are read together on purpose: a search that
 * costs little because it never finds anything is not a saving.
 */
public record KnowledgeRetrievalRowDto(String day, long searches, long found, long hits, double hitRate,
                                       double queryCostUsd) {
}
