package com.superagent.core.observability;

import java.time.Instant;
import java.util.Map;

/**
 * One model call: the cost ledger. {@code priceSnapshot} is the catalogue entry used at call time, so history keeps
 * its original prices even after a vendor changes them.
 */
public record ObsModelCall(
        String id,
        String traceId,
        String spanId,
        String model,
        String provider,
        Map<String, Object> priceSnapshot,
        long tokensIn,
        long tokensOut,
        long tokensCacheRead,
        long tokensCacheWrite,
        double costUsd,
        Integer ttftMs,
        Integer totalMs,
        ObsStatus status,
        String errorCode,
        Instant createdAt) {

    public ObsModelCall {
        model = model == null ? "" : model;
        provider = provider == null ? "" : provider;
        priceSnapshot = priceSnapshot == null ? Map.of() : Map.copyOf(priceSnapshot);
        status = status == null ? ObsStatus.OK : status;
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }
}
