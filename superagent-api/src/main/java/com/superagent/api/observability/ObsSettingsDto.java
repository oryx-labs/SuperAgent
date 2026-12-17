package com.superagent.api.observability;

import java.util.List;
import java.util.Map;

/**
 * A company's observability settings. Reading returns only the header names ({@code otlpHeaderNames}), never their
 * values; on save, {@code otlpHeaders} null keeps the stored ones and an empty map clears them.
 */
public record ObsSettingsDto(
        double alertCostUsd,
        double alertCostRiseRatio,
        double alertTaskCostUsd,
        double alertFailureRate,
        int alertMinTraces,
        double alertLatencyRatio,
        double alertProviderErrorRate,
        boolean otlpEnabled,
        String otlpEndpoint,
        List<String> otlpHeaderNames,
        Map<String, String> otlpHeaders,
        int detailRetentionDays,
        int rollupRetentionDays,
        double costStorageGbMonthUsd,
        double costExternalCallUsd,
        double alertQualityDrop) {
}
