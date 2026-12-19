package com.superagent.core.gateway;

/**
 * Per-company rate and concurrency limits for the model gateway, checked before each call gets a key. 0 means no
 * limit on that dimension. Requests are counted per fixed minute window; concurrency is the number of model calls in
 * flight (from the first key ask to the Worker reporting the call ended).
 *
 * @param userRequestsPerMinute    requests one person may start per minute
 * @param userConcurrency          model calls one person may have in flight at once
 * @param companyRequestsPerMinute requests the whole company may start per minute
 * @param companyConcurrency       model calls the whole company may have in flight at once
 */
public record GatewayLimits(
        int userRequestsPerMinute,
        int userConcurrency,
        int companyRequestsPerMinute,
        int companyConcurrency) {

    public static final GatewayLimits UNLIMITED = new GatewayLimits(0, 0, 0, 0);
    public static final GatewayLimits DEFAULTS = new GatewayLimits(120, 4, 1200, 64);

    public GatewayLimits {
        userRequestsPerMinute = clamp(userRequestsPerMinute, 0, 6000);
        userConcurrency = clamp(userConcurrency, 0, 128);
        companyRequestsPerMinute = clamp(companyRequestsPerMinute, 0, 60000);
        companyConcurrency = clamp(companyConcurrency, 0, 1024);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
