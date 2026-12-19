package com.superagent.api.gateway;

/** Company gateway policy exposed on the admin settings API. */
public final class GatewaySettingsDtos {

    private GatewaySettingsDtos() {
    }

    /**
     * @param reportMode      which usage source reports read: {@code LEGACY} (CLI tokens), {@code SHADOW} (same, gateway rows kept for reconciliation) or {@code GATEWAY_PRIMARY} (gateway settlements where present)
     * @param limits          rate and concurrency limits the gateway checks before a call gets a key
     * @param limitsInherited true when the company has never saved limits (the defaults apply)
     */
    public record View(String reportMode, Limits limits, boolean limitsInherited) {
    }

    /** 0 on a dimension means no limit there; values are clamped when saved. */
    public record Limits(int userRequestsPerMinute, int userConcurrency, int companyRequestsPerMinute,
                         int companyConcurrency) {
    }

    /** Partial update: a null field keeps the current policy; non-null replaces. */
    public record Update(String reportMode, Limits limits) {
    }
}
