package com.superagent.api.inbox;

/** A rule the pipeline suggests from what a person corrected: what to change, and why. */
public record RuleSuggestionDto(String kind, String value, int count, String suggestion) {}
