package com.superagent.api.observability;

/**
 * What the prompt cache did on one model over the range: how many tokens each call read from it, wrote to it, and
 * sent as plain input. A high reuse rate means the prefix is stable and the cache is warm; much writing with little
 * reading means it is being rebuilt—the prefix changes, or the gap between calls outlives the cache.
 */
public record ObsCacheRowDto(String model, int calls, long input, long cacheRead, long cacheWrite, double reuseRate) {
}
