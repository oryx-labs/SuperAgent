package com.superagent.api.provider;

/**
 * How the router weighs ability against price when it scores models for a task: {@code abilityWeight} 0.6 means
 * ability counts 60% and price 40%. 1 picks the most capable, 0 the cheapest.
 */
public record ModelRoutingWeightsDto(double abilityWeight) {
}
