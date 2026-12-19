package com.superagent.core.gateway;

import java.time.Instant;

/**
 * The model gateway's rate and concurrency counters, company-wide in the database: requests and calls in flight are
 * counted across every router, not per process (docs/prd/superagent-cluster.html §13). One request is admitted (and
 * counted) or refused in one atomic step, so two routers racing for the last slot admit only one.
 */
public interface GatewayLimitStore {

    /** Whether one model call may start: admitted, or refused with how many seconds until the minute window turns. */
    record Admission(boolean admitted, int retryAfterSeconds, String message) {
        public static Admission ok() {
            return new Admission(true, 0, null);
        }
    }

    /**
     * Takes the person's and the company's slot for one call about to get its first key. A refused request is not
     * counted. {@code callId == null} counts the request but takes no concurrency slot.
     */
    Admission acquire(String companyId, String userId, String callId, GatewayLimits limits, Instant now,
                      java.time.Duration maxCallAge);

    /** The call ended: its concurrency slot goes back. Unknown or already ended → nothing. */
    void release(String companyId, String callId);
}
