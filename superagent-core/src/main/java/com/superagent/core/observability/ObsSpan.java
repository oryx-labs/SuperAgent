package com.superagent.core.observability;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One step of a run. Model fields are filled for {@link ObsKind#MODEL}; the rest stay null. Attributes are a
 * controlled key/value map — never prompt or response text.
 */
public record ObsSpan(
        String id,
        String traceId,
        String parentSpanId,
        ObsKind kind,
        String name,
        String step,
        int attempt,
        Instant startedAt,
        Instant endedAt,
        ObsStatus status,
        String errorCode,
        String model,
        String provider,
        Long tokensIn,
        Long tokensOut,
        Long tokensCacheRead,
        Long tokensCacheWrite,
        Double costUsd,
        Map<String, Object> attributes,
        double sampleRate) {

    public ObsSpan {
        kind = kind == null ? ObsKind.TOOL : kind;
        name = name == null ? kind.name().toLowerCase() : name;
        attempt = Math.max(1, attempt);
        startedAt = startedAt == null ? Instant.now() : startedAt;
        status = status == null ? ObsStatus.RUNNING : status;
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
        sampleRate = sampleRate <= 0 ? 1 : sampleRate;
    }

    public ObsSpan ended(ObsStatus newStatus, String newErrorCode) {
        return new ObsSpan(id, traceId, parentSpanId, kind, name, step, attempt, startedAt, Instant.now(), newStatus,
                newErrorCode, model, provider, tokensIn, tokensOut, tokensCacheRead, tokensCacheWrite, costUsd,
                attributes, sampleRate);
    }

    public ObsSpan withModel(String newModel, String newProvider, long in, long out, long cacheRead, long cacheWrite,
                             Double newCostUsd) {
        return new ObsSpan(id, traceId, parentSpanId, kind, name, step, attempt, startedAt, endedAt, status,
                errorCode, newModel, newProvider, in, out, cacheRead, cacheWrite, newCostUsd, attributes, sampleRate);
    }

    public ObsSpan withSampleRate(double rate) {
        return new ObsSpan(id, traceId, parentSpanId, kind, name, step, attempt, startedAt, endedAt, status,
                errorCode, model, provider, tokensIn, tokensOut, tokensCacheRead, tokensCacheWrite, costUsd, attributes,
                rate);
    }

    public ObsSpan withAttribute(String key, Object value) {
        Map<String, Object> next = new LinkedHashMap<>(attributes);
        if (value == null) {
            next.remove(key);
        } else {
            next.put(key, value);
        }
        return new ObsSpan(id, traceId, parentSpanId, kind, name, step, attempt, startedAt, endedAt, status,
                errorCode, model, provider, tokensIn, tokensOut, tokensCacheRead, tokensCacheWrite, costUsd, next,
                sampleRate);
    }
}
