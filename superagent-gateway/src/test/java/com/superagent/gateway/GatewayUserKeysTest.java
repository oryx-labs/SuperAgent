package com.superagent.gateway;

import com.superagent.core.gateway.GatewayUserKey;
import com.superagent.core.gateway.GatewayUserKeyStore;
import com.superagent.core.gateway.ModelRunLease;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** One internal gateway key per person, issued on first need; rotating, revoking or leaving ends their run tokens. */
class GatewayUserKeysTest {

    private static final Instant T0 = Instant.parse("2026-12-18T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(T0, ZoneOffset.UTC);

    private final FakeStore store = new FakeStore();

    /** The gateway keys and the run grants wired to each other, as Spring does (the grants look the keys up lazily). */
    private final class Wired {
        final ModelRunGrants grants;
        final GatewayUserKeys keys;

        @SuppressWarnings("unchecked")
        Wired() {
            ObjectProvider<GatewayUserKeys> provider = mock(ObjectProvider.class);
            grants = new ModelRunGrants(CLOCK, provider);
            keys = new GatewayUserKeys(store, grants, CLOCK);
            when(provider.getIfAvailable()).thenReturn(keys);
        }

        ModelRunLease run(String user) {
            return TenantContext.call("acme",
                    () -> grants.issue("turn-" + user, "run-" + user, user, "deepseek", "m", Duration.ofMinutes(10)));
        }
    }

    @Test
    void ensureIssuesOneKeyPerPersonAndRotateShowsTheNewSecretOnce() {
        GatewayUserKeys keys = new Wired().keys;
        TenantContext.run("acme", () -> {
            GatewayUserKey first = keys.ensure("alice");
            assertThat(keys.ensure("alice")).isEqualTo(first);
            assertThat(store.listByUser("alice")).hasSize(1);

            GatewayUserKeys.Issued rotated = keys.rotate("alice", "admin");
            assertThat(rotated.plaintext()).startsWith("sa_gk_");
            assertThat(rotated.key().id()).isNotEqualTo(first.id());
            assertThat(keys.authenticate(rotated.plaintext())).get()
                    .extracting(GatewayUserKey::userId).isEqualTo("alice");
            assertThat(keys.authenticate("sa_gk_wrong")).isEmpty();
            assertThat(store.listByUser("alice")).extracting(GatewayUserKey::active)
                    .containsExactlyInAnyOrder(true, false);
        });
    }

    @Test
    void rotateAndRevokeEndTheOldKeyAndOutstandingRunTokens() {
        Wired w = new Wired();
        ModelRunLease aliceRun = w.run("alice");
        ModelRunLease bobRun = w.run("bob");
        String aliceKeyId = w.grants.find(aliceRun.token()).orElseThrow().userKeyId();
        assertThat(aliceKeyId).isNotBlank();

        TenantContext.run("acme", () -> w.keys.rotate("alice", "admin"));
        assertThat(w.grants.find(aliceRun.token()).orElseThrow().usable(T0)).isFalse();
        assertThat(w.grants.find(bobRun.token()).orElseThrow().usable(T0)).as("bob's run is untouched").isTrue();

        ModelRunLease aliceAgain = w.run("alice");
        assertThat(w.grants.find(aliceAgain.token()).orElseThrow().userKeyId()).isNotEqualTo(aliceKeyId);
        TenantContext.run("acme", () -> w.keys.revoke("alice", "admin"));
        assertThat(w.grants.find(aliceAgain.token()).orElseThrow().usable(T0)).isFalse();
        assertThat(TenantContext.call("acme", () -> w.keys.activeKeys())).extracting(GatewayUserKey::userId)
                .containsExactly("bob");
    }

    @Test
    void aDepartureRevokesTheKeyAndItsTokensInThatCompanyOnly() {
        Wired w = new Wired();
        ModelRunLease aliceRun = w.run("alice");
        TenantContext.run("acme", () -> w.keys.ensure("bob"));

        w.keys.onLeft(new EmployeeLeft("acme", "alice"));

        assertThat(w.grants.find(aliceRun.token()).orElseThrow().usable(T0)).isFalse();
        TenantContext.run("acme", () -> {
            assertThat(w.keys.activeKeys()).extracting(GatewayUserKey::userId).containsExactly("bob");
            GatewayUserKey renewed = w.keys.ensure("alice");
            assertThat(renewed.id()).isNotEqualTo(w.grants.find(aliceRun.token()).orElseThrow().userKeyId());
            assertThat(store.listByUser("alice")).extracting(GatewayUserKey::active)
                    .containsExactlyInAnyOrder(true, false);
        });
    }

    /** In-memory store; rows are visible only under the company that saved them. */
    static final class FakeStore implements GatewayUserKeyStore {
        private final Map<String, GatewayUserKey> byId = new LinkedHashMap<>();
        private final Map<String, String> companyOf = new LinkedHashMap<>();

        @Override
        public GatewayUserKey save(GatewayUserKey key) {
            String company = TenantContext.require();
            String existing = companyOf.get(key.id());
            if (existing != null && !existing.equals(company)) {
                throw new IllegalStateException("cross-tenant");
            }
            companyOf.put(key.id(), company);
            byId.put(key.id(), key);
            return key;
        }

        @Override
        public Optional<GatewayUserKey> find(String id) {
            return mine().stream().filter(k -> k.id().equals(id)).findFirst();
        }

        @Override
        public Optional<GatewayUserKey> findActive(String userId) {
            return mine().stream().filter(k -> k.userId().equals(userId) && k.active()).findFirst();
        }

        @Override
        public Optional<GatewayUserKey> findByHash(String keyHash) {
            return mine().stream().filter(k -> k.keyHash().equals(keyHash)).findFirst();
        }

        @Override
        public List<GatewayUserKey> listAll() {
            return mine();
        }

        @Override
        public List<GatewayUserKey> listByUser(String userId) {
            return mine().stream().filter(k -> k.userId().equals(userId)).toList();
        }

        @Override
        public void touch(String id, Instant usedAt) {
            find(id).ifPresent(k -> byId.put(k.id(), k.usedAt(usedAt)));
        }

        private List<GatewayUserKey> mine() {
            String company = TenantContext.require();
            return byId.values().stream().filter(k -> company.equals(companyOf.get(k.id()))).toList();
        }
    }
}
