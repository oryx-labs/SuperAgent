package com.superagent.core.task;

import java.time.Instant;

/**
 * One decision about which model runs a task, kept so anyone can see why it ran on what it ran on (and what that
 * cost). A task has one per run: the first before it starts, then one for each time it moved to a stronger model.
 *
 * @param by         who decided: {@link #BY_JUDGE}, {@link #BY_USER}, {@link #BY_FALLBACK}, {@link #BY_ESCALATION}, or
 *                   {@link #BY_DEFAULT} (tiers off: the creator's model or the configured default, nothing judged), or
 *                   {@link #BY_FIXED} (the admin holds tasks to a set of models: no judging, cheapest first, the next
 *                   dearer one after a failure), or {@link #BY_REVIEWER} (who checks, fixes or reviews the work, not
 *                   who runs it)
 * @param model      what it runs on; null only for {@link #BY_FIXED} when none of the fixed models is left to try, and
 *                   the task fails for the reason given
 * @param difficulty easy | medium | hard, as judged (null when nobody judged it)
 * @param judge      the model that judged it (null when none did)
 * @param candidates the models it could have run on, one per line, with tier and price
 * @param reasoning  why this one, in words
 * @param purpose    what the model is for: {@link #FOR_TASK} (null counts as it), {@link #FOR_SPEC},
 *                   {@link #FOR_CHECK}, {@link #FOR_FIX} or {@link #FOR_REVIEW}
 */
public record TaskModelChoice(String taskId, int seq, String by, String difficulty, String tier, String model,
                              String cli, String judge, String candidates, String reasoning, Instant createdAt,
                              /** The rule set and tier boundaries it was chosen under; null when nobody recorded one. */
                              String rulesVersion,
                              String purpose) {

    public TaskModelChoice(String taskId, int seq, String by, String difficulty, String tier, String model,
                           String cli, String judge, String candidates, String reasoning, Instant createdAt) {
        this(taskId, seq, by, difficulty, tier, model, cli, judge, candidates, reasoning, createdAt, null, null);
    }

    public TaskModelChoice(String taskId, int seq, String by, String difficulty, String tier, String model,
                           String cli, String judge, String candidates, String reasoning, Instant createdAt,
                           String rulesVersion) {
        this(taskId, seq, by, difficulty, tier, model, cli, judge, candidates, reasoning, createdAt, rulesVersion, null);
    }

    public static final String BY_JUDGE = "judge";
    public static final String BY_USER = "user";
    public static final String BY_FALLBACK = "fallback";
    public static final String BY_ESCALATION = "escalation";
    public static final String BY_DEFAULT = "default";
    public static final String BY_FIXED = "fixed";
    /** The model that reviews or checks a task's work: another one than the one that did it, where there is another. */
    public static final String BY_REVIEWER = "reviewer";
    /** An A/B experiment chose the model for this task. */
    public static final String BY_EXPERIMENT = "experiment";

    /** What a chosen model is for: the task itself, its spec, a check of its output, a fix round, or its review. */
    public static final String FOR_TASK = "task";
    public static final String FOR_SPEC = "spec";
    public static final String FOR_CHECK = "check";
    public static final String FOR_FIX = "fix";
    public static final String FOR_REVIEW = "review";

    /** Nothing left to run it on: the task is to fail, not to fall back to some other model. */
    public boolean refused() {
        return model == null && BY_FIXED.equals(by);
    }

    public TaskModelChoice withSeq(int n) {
        return new TaskModelChoice(taskId, n, by, difficulty, tier, model, cli, judge, candidates, reasoning, createdAt,
                rulesVersion, purpose);
    }

    public TaskModelChoice withRulesVersion(String v) {
        return new TaskModelChoice(taskId, seq, by, difficulty, tier, model, cli, judge, candidates, reasoning,
                createdAt, v, purpose);
    }

    public TaskModelChoice withPurpose(String p) {
        return new TaskModelChoice(taskId, seq, by, difficulty, tier, model, cli, judge, candidates, reasoning,
                createdAt, rulesVersion, p);
    }
}
