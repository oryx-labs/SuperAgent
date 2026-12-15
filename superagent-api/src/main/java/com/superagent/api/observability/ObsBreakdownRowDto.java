package com.superagent.api.observability;

/** One slice of the overview (a person, project, agent, model or step): runs, outcome, cost and p95. */
public record ObsBreakdownRowDto(String key, int traces, int done, int failed, double costUsd, long p95Ms) {
}
