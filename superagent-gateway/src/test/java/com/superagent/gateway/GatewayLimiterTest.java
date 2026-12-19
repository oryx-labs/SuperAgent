package com.superagent.gateway;

import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.gateway.WorkerGateway;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GatewayLimiterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-18T00:00:10Z"));

    @Test
    void perUserRequestsPerMinuteAreCountedInFixedWindowsAndRefusedOnesAreNotCounted() {
        GatewayLimiter limiter = new GatewayLimiter(() -> new GatewayLimits(2, 0, 0, 0), clock);
        limiter.acquire("acme", "alice", "c1");
        limiter.acquire("acme", "alice", "c2");
        assertThatThrownBy(() -> limiter.acquire("acme", "alice", "c3"))
                .isInstanceOfSatisfying(WorkerGateway.RateLimited.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(50)); // 00:00:10 → 50s left in the minute
        limiter.acquire("acme", "bob", "c4"); // another person is not affected

        clock.set(Instant.parse("2026-12-18T00:01:00Z")); // next minute: fresh window
        limiter.acquire("acme", "alice", "c5");
    }

    @Test
    void concurrencyIsPerUserAndPerCompanyAndFreedWhenTheCallEnds() {
        GatewayLimiter limiter = new GatewayLimiter(() -> new GatewayLimits(0, 1, 0, 2), clock);
        limiter.acquire("acme", "alice", "c1");
        assertThatThrownBy(() -> limiter.acquire("acme", "alice", "c2"))
                .isInstanceOf(WorkerGateway.RateLimited.class);
        limiter.acquire("acme", "bob", "c3");
        assertThatThrownBy(() -> limiter.acquire("acme", "carol", "c4"))
                .as("company concurrency").isInstanceOf(WorkerGateway.RateLimited.class);
        limiter.acquire("other", "alice", "c5"); // another company is not affected

        limiter.release("c1");
        limiter.acquire("acme", "alice", "c6");
        limiter.release("ghost"); // unknown call: nothing

        // a slot no Worker ever reported ended is dropped after MAX_CALL_AGE
        clock.set(clock.instant().plus(GatewayLimiter.MAX_CALL_AGE).plusSeconds(1));
        limiter.acquire("acme", "alice", "c7");
    }

    @Test
    void aCallWithoutCallIdCountsRequestsButTakesNoConcurrencySlot() {
        GatewayLimiter limiter = new GatewayLimiter(() -> new GatewayLimits(0, 1, 0, 0), clock);
        limiter.acquire("acme", "alice", null);
        limiter.acquire("acme", "alice", null);
        assertThat(limiter.inFlightCount()).isZero();
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
