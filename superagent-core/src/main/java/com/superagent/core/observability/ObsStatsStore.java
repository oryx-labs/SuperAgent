package com.superagent.core.observability;

import java.time.Instant;
import java.util.List;

/**
 * Aggregates over the observability detail, computed in the database: the pages and the alerts never read raw rows
 * into memory, so a busy company's month adds up as exactly as a quiet one's week. Scoped to the current company.
 * Percentiles are exact (nearest rank).
 */
public interface ObsStatsStore {

    enum Dimension { USER, PROJECT, AGENT, MODEL, STEP }

    record TraceTotals(int traces, int done, int failed, int running, long p95Ms) {
    }

    record CallTotals(int calls, double costUsd, long tokensIn, long tokensOut) {
    }

    record ModelRow(String model, String provider, int calls, double costUsd, long tokensIn, long tokensOut,
                    long tokensCacheRead, long tokensCacheWrite, int errors, long avgMs, long p95Ms) {
    }

    /** One slice of runs; for {@link Dimension#MODEL} the latency is that model's calls', for STEP its turns'. */
    record GroupRow(String key, int traces, int done, int failed, double costUsd, long p95Ms) {
    }

    /** {@code flow} and {@code model} are null when grouped by type only. */
    record QualityRow(String flow, String model, String type, int count, double sum) {
    }

    record CostSplit(double failedRunUsd, double errorCallUsd, int successes, double successCostUsd,
                     double medianTaskUsd) {
    }

    record TaskCost(String traceId, String title, double costUsd) {
    }

    record Latency(int count, long p50Ms, long p95Ms, long p99Ms) {
    }

    TraceTotals traces(Instant from, Instant to, String userId);

    CallTotals calls(Instant from, Instant to, String userId);

    List<ModelRow> models(Instant from, Instant to);

    /** The {@code limit} slices with the highest cost (then most runs). */
    List<GroupRow> groups(Instant from, Instant to, Dimension dimension, int limit);

    List<QualityRow> quality(Instant from, Instant to, boolean byWork);

    CostSplit costSplit(Instant from, Instant to);

    /** Tasks costing at least {@code atLeast}, dearest first. */
    List<TaskCost> costlyTasks(Instant from, Instant to, double atLeast, int limit);

    /** Durations of the traces that ended in the range. */
    Latency latency(Instant from, Instant to);
}
