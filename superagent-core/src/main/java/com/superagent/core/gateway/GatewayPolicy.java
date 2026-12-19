package com.superagent.core.gateway;

/**
 * Per-company model-gateway policy: which usage source reports read, and the gateway's rate and concurrency limits.
 * There is no per-company or per-CLI switch: every CLI whose protocol the gateway proxies runs through it.
 *
 * @param reportMode which usage source reports treat as primary (shadow rows are always written)
 * @param limits     rate and concurrency limits checked by the gateway
 */
public record GatewayPolicy(
        GatewayReportMode reportMode,
        GatewayLimits limits) {

    public static final GatewayReportMode DEFAULT_REPORT_MODE = GatewayReportMode.LEGACY;

    public GatewayPolicy {
        limits = limits == null ? GatewayLimits.DEFAULTS : limits;
    }

    public static GatewayPolicy defaults() {
        return new GatewayPolicy(DEFAULT_REPORT_MODE, GatewayLimits.DEFAULTS);
    }
}
