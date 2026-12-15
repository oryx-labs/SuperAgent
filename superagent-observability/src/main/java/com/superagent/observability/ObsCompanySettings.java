package com.superagent.observability;

import java.util.Map;

/**
 * A company's own observability settings: alert thresholds, where its traces are pushed, and how long its data is
 * kept. Kept per company in the system settings; {@code otlpHeaders} are stored encrypted with the company's data key.
 */
public record ObsCompanySettings(
        double alertCostUsd,
        /** The last day's cost over the daily average of the week before; 2 = double. 0: off. */
        double alertCostRiseRatio,
        /** One task's model cost that warrants an alert of its own. 0: off. */
        double alertTaskCostUsd,
        double alertFailureRate,
        int alertMinTraces,
        /** p95 of the last day over the week before it; 1.5 = 50% slower. 0: off. */
        double alertLatencyRatio,
        /** A provider's failed share of model calls in the last hour. 0: off. */
        double alertProviderErrorRate,
        boolean otlpEnabled,
        String otlpEndpoint,
        Map<String, String> otlpHeaders,
        int detailRetentionDays,
        int rollupRetentionDays) {

    public static final int DEFAULT_DETAIL_DAYS = 30;
    public static final int DEFAULT_ROLLUP_DAYS = 396;
    public static final int DEFAULT_MIN_TRACES = 20;

    public ObsCompanySettings {
        alertCostUsd = Math.max(0, alertCostUsd);
        alertCostRiseRatio = alertCostRiseRatio <= 1 ? 0 : alertCostRiseRatio;
        alertTaskCostUsd = Math.max(0, alertTaskCostUsd);
        alertFailureRate = Math.max(0, Math.min(1, alertFailureRate));
        alertMinTraces = alertMinTraces <= 0 ? DEFAULT_MIN_TRACES : alertMinTraces;
        alertLatencyRatio = alertLatencyRatio <= 1 ? 0 : alertLatencyRatio;
        alertProviderErrorRate = Math.max(0, Math.min(1, alertProviderErrorRate));
        otlpEndpoint = otlpEndpoint == null ? "" : otlpEndpoint.strip();
        otlpHeaders = otlpHeaders == null ? Map.of() : Map.copyOf(otlpHeaders);
        detailRetentionDays = detailRetentionDays <= 0 ? DEFAULT_DETAIL_DAYS : Math.min(detailRetentionDays, 365);
        rollupRetentionDays = rollupRetentionDays <= 0 ? DEFAULT_ROLLUP_DAYS : Math.min(rollupRetentionDays, 3650);
    }

    public static ObsCompanySettings defaults() {
        return new ObsCompanySettings(0, 0, 0, 0, DEFAULT_MIN_TRACES, 0, 0, false, "", Map.of(), DEFAULT_DETAIL_DAYS,
                DEFAULT_ROLLUP_DAYS);
    }

    public boolean pushes() {
        return otlpEnabled && !otlpEndpoint.isEmpty();
    }
}
