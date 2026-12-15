package com.superagent.api.observability;

/** Admin-facing experiment settings: two models, the share sent to B, and whether it runs. */
public record ObsExperimentConfigDto(
        String key,
        boolean enabled,
        String modelA,
        String modelB,
        double shareB) {
}
