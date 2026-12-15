package com.superagent.api.observability;

/** Cost breakdown row. */
public record ObsCostRowDto(String key, int calls, double costUsd, long tokens) {
}
