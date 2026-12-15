package com.superagent.api.observability;

/** A deterministic assignment: the same key and unit always land in the same variant. */
public record ObsExperimentAssignDto(String experiment, String unit, String variant) {
}
