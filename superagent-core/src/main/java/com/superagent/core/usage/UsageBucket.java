package com.superagent.core.usage;

import java.time.Instant;

/**
 * Usage rows added up for one combination of group values and model. Only the dimensions asked for are set
 * ({@code day}, {@code hour}, {@code user}, {@code agentId}, {@code projectId}, {@code taskId}, {@code source},
 * {@code step}); {@code model} is always set. {@code runs} counts records and {@code priced} those with a cost;
 * {@code costUsd} is the sum of the priced ones (null when none is priced). {@code chatReplies} is the number of
 * distinct chat replies (message ids) the rows carry.
 */
public record UsageBucket(String day, String hour, String user, String agentId, String projectId, String taskId,
                          String model, String source, String step,
                          long input, long cacheRead, long cacheWrite, long cacheWrite1h, long output, long reasoning,
                          int runs, int priced, Double costUsd, long chatReplies, Instant lastAt) {

    public long total() {
        return input + cacheRead + cacheWrite + output;
    }

    public boolean costPartial() {
        return priced < runs;
    }
}
