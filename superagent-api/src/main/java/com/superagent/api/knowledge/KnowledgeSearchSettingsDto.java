package com.superagent.api.knowledge;

/**
 * Company-wide knowledge search limits: when vectors are used, the most hits one search returns, the longest
 * snippet, how many searches one agent round may make, and whether the company's model reranks the hits.
 *
 * @param vectorMode {@code auto} (keyword first, vectors only when text is short), {@code always}, or {@code off}
 * @param rerank     reorder the merged hits with the company's model (off by default)
 */
public record KnowledgeSearchSettingsDto(String vectorMode, int maxHits, int snippetChars, int maxPerRound,
                                         boolean rerank) {
    public KnowledgeSearchSettingsDto(String vectorMode, int maxHits, int snippetChars, int maxPerRound) {
        this(vectorMode, maxHits, snippetChars, maxPerRound, false);
    }
}
