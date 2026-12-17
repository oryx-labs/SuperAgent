package com.superagent.api.observability;

import java.util.List;

/**
 * The baseline a default is calibrated against, per kind of work: how often runs had to escalate, fail or go back to
 * rework, what one successful run costs, and how many review rounds it took. {@code advice} holds codes the page
 * translates ({@code ESCALATION_HIGH}, {@code FAILURE_HIGH}, {@code REWORK_HIGH}, {@code COST_HIGH},
 * {@code REVIEW_ROUNDS_HIGH}, {@code REVIEW_THIN}); nothing here changes a setting.
 */
public record ObsBaselineDto(List<Row> rows, Review review) {

    public record Row(String flow, int tasks, int done, int failed, double successRate, double costUsd,
                      double perSuccessUsd, double escalatedShare, double reworkShare, double humanShare,
                      long p95Ms, int reviewP95, List<String> advice,
                      /** {@code basic} / {@code standard} / {@code advanced}, or null to leave the default as it is. */
                      String suggestedTier,
                      /** What the review round cap should be about, from this kind of work's p95; 0: no data. */
                      int suggestedRounds,
                      /** What a task's spend cap should be about (twice the p95 task cost, rounded up); 0: no data. */
                      double suggestedCapUsd) {
    }

    /** Review rounds per task (how often the reviewer's model was chosen), and a cap the data supports. */
    public record Review(int tasks, double medianRounds, int p95Rounds, int suggestedRounds) {
    }
}
