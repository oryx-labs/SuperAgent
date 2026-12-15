package com.superagent.api.observability;

/** How tasks got their model: who decided ({@code by}), on what, how often, and how those runs ended. */
public record ObsRoutingRowDto(String by, String model, String tier, int count, int done, int failed) {
}
