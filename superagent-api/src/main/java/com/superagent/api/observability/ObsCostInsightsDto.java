package com.superagent.api.observability;

import java.util.List;

/**
 * Where the money went beyond "by model": spent on runs that failed or were stopped, on model calls that errored,
 * what one successful task costs, the tasks that cost far more than the usual one, model cost per pool, time
 * spent on Workers, and what storage and outside calls come to at the company's unit prices (an estimate: 0 means
 * that resource is not priced).
 */
public record ObsCostInsightsDto(double totalUsd, double wasteUsd, double failedRunUsd, double errorCallUsd,
                                 int successes, double costPerSuccessUsd, double medianTaskUsd,
                                 int workerRuns, int workerSpans, long workerMs,
                                 List<Pool> pools,
                                 long storageBytes, double storageUsd, int externalMcp, int externalHttp,
                                 double externalUsd,
                                 List<Anomaly> anomalies) {

    /** A pool's share of the model cost: the kind of run it was for, or OTHER when it had no trace. */
    public record Pool(String pool, int calls, double costUsd) {
    }

    public record Anomaly(String traceId, String title, double costUsd, double timesMedian) {
    }
}
