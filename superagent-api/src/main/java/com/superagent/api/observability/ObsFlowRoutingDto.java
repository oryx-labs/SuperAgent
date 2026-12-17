package com.superagent.api.observability;

/** Runs of one kind of work whose model was chosen one way: volume, outcome, model cost and p95 duration. */
public record ObsFlowRoutingDto(String flow, String routing, int traces, int done, int failed, double costUsd,
                                long p95Ms) {
}
