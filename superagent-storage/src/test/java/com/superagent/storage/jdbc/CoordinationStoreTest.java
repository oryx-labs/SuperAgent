package com.superagent.storage.jdbc;

import com.superagent.core.auth.AuthAttemptStore;
import com.superagent.core.auth.OAuthStateStore;
import com.superagent.core.gateway.GatewayLimitStore;
import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The cluster-wide coordination state: failed sign-ins, OAuth/SSO handshake states and gateway counters. */
@ExtendWith(InCompany.class)
class CoordinationStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:00:10Z");

    @Test
    void failedSignInsAccumulateUnderLockAndClear() {
        JdbcTemplate jdbc = PgTestDb.fresh("auth-attempt");
        PgAuthAttemptStore store = new PgAuthAttemptStore(jdbc);

        assertThat(store.find("acme", "password", "ada")).isEmpty();
        store.update("acme", "password", "ada", cur -> new AuthAttemptStore.Attempt(
                List.of(NOW.minusSeconds(90), NOW), null));
        assertThat(store.find("acme", "password", "ada")).get()
                .satisfies(a -> assertThat(a.failures()).containsExactly(NOW.minusSeconds(90), NOW));

        // Two routers failing at once both count: each update sees the last one's result.
        store.update("acme", "password", "ada", cur -> new AuthAttemptStore.Attempt(
                List.of(cur.failures().get(1), NOW.plusSeconds(1)), NOW.plus(Duration.ofMinutes(15))));
        assertThat(store.find("acme", "password", "ada")).get()
                .satisfies(a -> assertThat(a.lockedUntil()).isEqualTo(NOW.plus(Duration.ofMinutes(15))));

        // Returning null clears the row.
        assertThat(store.update("acme", "password", "ada", cur -> null)).isEqualTo(AuthAttemptStore.Attempt.NONE);
        assertThat(store.find("acme", "password", "ada")).isEmpty();

        store.update("acme", "mfa", "ada", cur -> new AuthAttemptStore.Attempt(List.of(NOW), null));
        store.clear("acme", "mfa", "ada");
        assertThat(store.find("acme", "mfa", "ada")).isEmpty();

        // Another company is a separate namespace.
        store.update("beta", "password", "ada", cur -> new AuthAttemptStore.Attempt(List.of(NOW), null));
        assertThat(store.find("acme", "password", "ada")).isEmpty();
        assertThat(store.find("beta", "password", "ada")).isPresent();
    }

    @Test
    void handshakeStatesAreTakenOnceAndExpire() {
        JdbcTemplate jdbc = PgTestDb.fresh("oauth-state");
        PgOAuthStateStore store = new PgOAuthStateStore(jdbc);
        Instant now = Instant.parse("2026-12-19T10:00:00Z");

        store.save(new OAuthStateStore.State("st1", "sso", "acme", "{\"provider\":\"okta\"}", now.plusSeconds(600),
                now));
        store.save(new OAuthStateStore.State("st2", "knowledge", "acme", "{}", now.minusSeconds(1), now.minusSeconds(60)));

        assertThat(store.take("connector", "st1", now)).as("wrong kind").isEmpty();
        assertThat(store.take("sso", "st1", now)).get().satisfies(s -> {
            assertThat(s.companyId()).isEqualTo("acme");
            assertThat(s.payload()).isEqualTo("{\"provider\":\"okta\"}");
        });
        assertThat(store.take("sso", "st1", now)).as("single use").isEmpty();
        assertThat(store.take("knowledge", "st2", now)).as("expired").isEmpty();

        store.save(new OAuthStateStore.State("st3", "sso", "acme", "{}", now.minusSeconds(1), now.minusSeconds(61)));
        store.prune(now);
        assertThat(store.take("sso", "st3", now)).isEmpty();
    }

    @Test
    void gatewayCountersLimitAcrossCallsAndFreeSlots() {
        JdbcTemplate jdbc = PgTestDb.fresh("gateway-limit");
        PgGatewayLimitStore store = new PgGatewayLimitStore(jdbc);
        Duration maxAge = Duration.ofMinutes(15);
        GatewayLimits limits = new GatewayLimits(2, 0, 0, 0);

        assertThat(store.acquire("acme", "alice", "c1", limits, NOW, maxAge).admitted()).isTrue();
        assertThat(store.acquire("acme", "alice", "c2", limits, NOW, maxAge).admitted()).isTrue();
        GatewayLimitStore.Admission refused = store.acquire("acme", "alice", "c3", limits, NOW, maxAge);
        assertThat(refused.admitted()).isFalse();
        assertThat(refused.retryAfterSeconds()).isEqualTo(50);
        assertThat(store.acquire("acme", "bob", "c4", limits, NOW, maxAge).admitted()).isTrue();
        assertThat(store.acquire("beta", "alice", "c5", limits, NOW, maxAge).admitted()).isTrue();
        // The refused request was not counted: the next minute starts at 0, and the window before accepts no more.
        Instant nextMinute = Instant.parse("2026-12-19T10:01:00Z");
        assertThat(store.acquire("acme", "alice", "c6", limits, nextMinute, maxAge).admitted()).isTrue();
        assertThat(store.acquire("acme", "alice", "c7", limits, nextMinute, maxAge).admitted()).isTrue();
        assertThat(store.acquire("acme", "alice", "c8", limits, nextMinute, maxAge).admitted()).isFalse();

        // Concurrency: per user and per company; a released call frees its slot; a stale one is dropped.
        GatewayLimits concurrency = new GatewayLimits(0, 1, 0, 2);
        store.release("acme", "c1");
        store.release("acme", "c2");
        store.release("acme", "c4");
        store.release("acme", "c6");
        store.release("acme", "c7");
        assertThat(store.acquire("acme", "alice", "d1", concurrency, nextMinute, maxAge).admitted()).isTrue();
        assertThat(store.acquire("acme", "alice", "d2", concurrency, nextMinute, maxAge).admitted()).isFalse();
        assertThat(store.acquire("acme", "bob", "d3", concurrency, nextMinute, maxAge).admitted()).isTrue();
        assertThat(store.acquire("acme", "carol", "d4", concurrency, nextMinute, maxAge).admitted()).isFalse();
        store.release("acme", "d1");
        assertThat(store.acquire("acme", "alice", "d5", concurrency, nextMinute, maxAge).admitted()).isTrue();
        store.release("acme", "ghost"); // unknown call: nothing
        assertThat(store.acquire("acme", "alice", "d6", concurrency,
                nextMinute.plus(maxAge).plusSeconds(1), maxAge).admitted()).isTrue();
    }
}
