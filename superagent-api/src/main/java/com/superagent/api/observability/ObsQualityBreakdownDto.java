package com.superagent.api.observability;

/** A quality signal's rate for one kind of work on one model; {@code count} says how much to trust it. */
public record ObsQualityBreakdownDto(String flow, String model, String type, int count, double rate) {
}
