package com.superagent.api.observability;

/** One experiment variant over a range: its tasks, how they ended, what they cost and their p95 duration. */
public record ObsExperimentRowDto(
        String experiment,
        String variant,
        String model,
        int runs,
        int done,
        int failed,
        double costUsd,
        double errorRate,
        long p95Ms) {
}
