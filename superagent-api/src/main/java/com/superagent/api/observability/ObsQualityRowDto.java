package com.superagent.api.observability;

/** One quality signal type aggregated over a range. */
public record ObsQualityRowDto(String type, int count, double sum) {
}
