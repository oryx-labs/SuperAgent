package com.superagent.core.observability;

import java.util.Optional;

/** Experiment configuration and per-task assignment, scoped to the current company. */
public interface ObsExperimentStore {

    Optional<ObsExperimentConfig> config();

    void saveConfig(ObsExperimentConfig config);

    Optional<ObsExperimentAssignment> assignment(String taskId);

    void saveAssignment(ObsExperimentAssignment assignment);

    /** How the tasks in each variant ran: runs, outcome, their model cost, and p95 duration. */
    record VariantRow(String key, String variant, String model, int runs, int done, int failed, double costUsd,
                      long p95Ms) {
    }

    /** Tasks assigned in the range, by experiment and variant. */
    java.util.List<VariantRow> variants(java.time.Instant from, java.time.Instant to);
}
