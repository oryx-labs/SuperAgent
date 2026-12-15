package com.superagent.api.observability;

import java.util.List;

/**
 * Where the money went beyond "by model": spent on runs that failed or were stopped, on model calls that errored,
 * what one successful task costs, and the tasks that cost far more than the usual one.
 */
public record ObsCostInsightsDto(double totalUsd, double wasteUsd, double failedRunUsd, double errorCallUsd,
                                 int successes, double costPerSuccessUsd, double medianTaskUsd,
                                 List<Anomaly> anomalies) {

    public record Anomaly(String traceId, String title, double costUsd, double timesMedian) {
    }
}
