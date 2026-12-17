package com.superagent.api.knowledge;

/**
 * Company-wide knowledge search limits: when vectors are used, the most hits one search returns, the longest
 * snippet, and how many searches one agent round may make.
 *
 * @param vectorMode {@code auto} (keyword first, vectors only when text is short), {@code always}, or {@code off}
 */
public record KnowledgeSearchSettingsDto(String vectorMode, int maxHits, int snippetChars, int maxPerRound) {
}
