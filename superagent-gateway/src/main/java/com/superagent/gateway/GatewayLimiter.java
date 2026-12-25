package com.superagent.gateway;

import com.superagent.core.gateway.GatewayLimitStore;
import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.gateway.WorkerGateway;
import com.superagent.core.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Per-company request-rate and concurrency limits for model calls. Kept in the database when one is wired
 * ({@link GatewayLimitStore}), so every router counts and limits the same; in memory otherwise (tests). A call takes
 * its slot on its first key ask (asking past a failed key for the same call doesn't count again) and gives it back
 * when the Worker reports the call ended; a slot not reported ended within {@link #MAX_CALL_AGE} is dropped. Requests
 * are counted per fixed minute window; a refused request is not counted.
 */
@Component
public class GatewayLimiter {

    static final Duration MAX_CALL_AGE = Duration.ofMinutes(15);

    private record Window(long minute, int count) {
    }

    private record Slot(String companyId, String userId, Instant startedAt) {
    }

    private final Supplier<GatewayLimits> limits;
    private final Clock clock;
    private final Map<String, Window> windows = new HashMap<>(); // "c:<company>" / "u:<company>:<user>"
    private final Map<String, Slot> inFlight = new HashMap<>(); // callId → slot
    private GatewayLimitStore store; // null: in memory (tests)
    private com.superagent.core.security.AgentActionRecorder actions; // null in tests: nothing recorded
    private final Map<String, Long> refusedAt = new HashMap<>();

    @Autowired(required = false)
    void setActions(com.superagent.core.security.AgentActionRecorder actions) {
        this.actions = actions;
    }

    @Autowired(required = false)
    void setStore(GatewayLimitStore store) {
        this.store = store;
    }

    @Autowired
    public GatewayLimiter(GatewayPolicyService policy, Clock clock) {
        this(() -> policy.get().limits(), clock);
    }

    /** Explicit limits (tests). */
    public GatewayLimiter(Supplier<GatewayLimits> limits, Clock clock) {
        this.limits = limits;
        this.clock = clock;
    }

    /**
     * Takes the person's and the company's slot for one call about to get its first key. Throws
     * {@link WorkerGateway.RateLimited} when a limit is reached. {@code callId == null} (a Worker that sends no call
     * id) still counts the request, but has no concurrency slot to take or give back.
     */
    public void acquire(String companyId, String userId, String callId) {
        try {
            acquireSlot(companyId, userId, callId);
        } catch (WorkerGateway.RateLimited e) {
            recordRefusal(userId, e.getMessage());
            throw e;
        }
    }

    /** One agent_action row per person per minute when the gateway rate limit refuses a call (merged to avoid noise). */
    private void recordRefusal(String userId, String reason) {
        if (actions == null) {
            return;
        }
        long minute = clock.millis() / 60_000;
        String key = String.valueOf(userId);
        synchronized (refusedAt) {
            Long before = refusedAt.get(key);
            if (before != null && before == minute) {
                return;
            }
            refusedAt.put(key, minute);
        }
        try {
            String why = reason != null && reason.length() > 500 ? reason.substring(0, 500) : reason;
            actions.record(new com.superagent.core.security.AgentAction(java.util.UUID.randomUUID().toString(),
                    clock.instant(), userId, null, null, null, null, null, "gateway", "rate_limit",
                    com.superagent.core.security.AgentAction.WRITE, null,
                    com.superagent.core.security.AgentAction.BLOCKED, why, null));
        } catch (RuntimeException e) {
            // recording must never replace the refusal
        }
    }

    private void acquireSlot(String companyId, String userId, String callId) {
        GatewayLimits l = limits.get();
        if (l == null) {
            return;
        }
        Instant now = clock.instant();
        if (store != null) {
            GatewayLimitStore.Admission a = store.acquire(companyId, userId, callId, l, now, MAX_CALL_AGE);
            if (!a.admitted()) {
                throw new WorkerGateway.RateLimited(a.retryAfterSeconds(), a.message());
            }
            return;
        }
        acquireInMemory(companyId, userId, callId, l, now);
    }

    private synchronized void acquireInMemory(String companyId, String userId, String callId, GatewayLimits l,
                                              Instant now) {
        purge(now);
        long minute = now.getEpochSecond() / 60;
        String companyKey = "c:" + companyId;
        String userKey = "u:" + companyId + ":" + userId;

        if (callId != null) {
            if (l.userConcurrency() > 0 && countInFlight(companyId, userId) >= l.userConcurrency()) {
                throw new WorkerGateway.RateLimited(1,
                        "该用户同时进行的模型调用已达上限（" + l.userConcurrency() + "）");
            }
            if (l.companyConcurrency() > 0 && countCompanyInFlight(companyId) >= l.companyConcurrency()) {
                throw new WorkerGateway.RateLimited(1,
                        "公司同时进行的模型调用已达上限（" + l.companyConcurrency() + "）");
            }
        }
        if (l.userRequestsPerMinute() > 0 && count(userKey, minute) >= l.userRequestsPerMinute()) {
            throw new WorkerGateway.RateLimited(secondsLeft(now),
                    "该用户每分钟模型调用次数已达上限（" + l.userRequestsPerMinute() + "）");
        }
        if (l.companyRequestsPerMinute() > 0 && count(companyKey, minute) >= l.companyRequestsPerMinute()) {
            throw new WorkerGateway.RateLimited(secondsLeft(now),
                    "公司每分钟模型调用次数已达上限（" + l.companyRequestsPerMinute() + "）");
        }
        bump(userKey, minute);
        bump(companyKey, minute);
        if (callId != null) {
            inFlight.put(callId, new Slot(companyId, userId, now));
        }
    }

    /** The call ended: its slot goes back. Unknown or already ended → nothing. */
    public void release(String callId) {
        if (callId == null) {
            return;
        }
        if (store != null) {
            TenantContext.current().ifPresent(company -> store.release(company, callId));
            return;
        }
        synchronized (this) {
            inFlight.remove(callId);
        }
    }

    private void bump(String key, long minute) {
        Window w = windows.get(key);
        windows.put(key, w == null || w.minute() != minute ? new Window(minute, 1) : new Window(minute, w.count() + 1));
    }

    private int count(String key, long minute) {
        Window w = windows.get(key);
        return w == null || w.minute() != minute ? 0 : w.count();
    }

    private int countInFlight(String companyId, String userId) {
        int n = 0;
        for (Slot s : inFlight.values()) {
            if (s.companyId().equals(companyId) && s.userId().equals(userId)) {
                n++;
            }
        }
        return n;
    }

    private int countCompanyInFlight(String companyId) {
        int n = 0;
        for (Slot s : inFlight.values()) {
            if (s.companyId().equals(companyId)) {
                n++;
            }
        }
        return n;
    }

    private void purge(Instant now) {
        Instant cutoff = now.minus(MAX_CALL_AGE);
        inFlight.values().removeIf(s -> s.startedAt().isBefore(cutoff));
        long minute = now.getEpochSecond() / 60;
        windows.values().removeIf(w -> w.minute() < minute - 1);
    }

    private static int secondsLeft(Instant now) {
        return (int) (60 - (now.getEpochSecond() % 60));
    }

    /** Calls in flight right now (tests with the in-memory counters). */
    synchronized int inFlightCount() {
        return inFlight.size();
    }
}
