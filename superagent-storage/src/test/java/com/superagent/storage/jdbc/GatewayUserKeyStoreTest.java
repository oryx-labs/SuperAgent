package com.superagent.storage.jdbc;

import com.superagent.core.gateway.GatewayUserKey;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One active internal gateway key per person, newest first in the history; each company sees its own only. */
class GatewayUserKeyStoreTest {

    private static final Instant T0 = Instant.parse("2026-12-18T00:00:00Z");

    @Test
    void oneActiveKeyPerPersonAndRotatedOnesKept() {
        JdbcTemplate jdbc = PgTestDb.fresh("usergatewaykey");
        PgGatewayUserKeyStore store = new PgGatewayUserKeyStore(jdbc);

        TenantContext.run("acme", () -> {
            assertThat(store.findActive("u1")).isEmpty();
            GatewayUserKey first = store.save(new GatewayUserKey("k1", "u1", "h1", T0, null, null, null));
            assertThat(store.findActive("u1")).contains(first);
            assertThat(store.findByHash("h1")).contains(first);
            assertThat(store.find("k1")).contains(first);

            store.save(first.rotated(T0.plusSeconds(60)));
            GatewayUserKey second = store.save(new GatewayUserKey("k2", "u1", "h2", T0.plusSeconds(60), null, null, null));
            assertThat(store.findActive("u1")).contains(second);
            assertThat(store.findByHash("h1")).get().extracting(GatewayUserKey::active).isEqualTo(false);
            assertThat(store.listByUser("u1")).extracting(GatewayUserKey::id).containsExactly("k2", "k1");

            store.touch("k2", T0.plusSeconds(120));
            assertThat(store.findActive("u1")).get().extracting(GatewayUserKey::lastUsedAt)
                    .isEqualTo(T0.plusSeconds(120));
            assertThat(store.listAll()).hasSize(2);
        });
        TenantContext.run("other", () -> {
            assertThat(store.findActive("u1")).as("another company's key").isEmpty();
            assertThat(store.findByHash("h1")).isEmpty();
            assertThat(store.listAll()).isEmpty();
        });
        assertThatThrownBy(() -> store.findActive("u1")).as("no company, no query").isInstanceOf(RuntimeException.class);
    }

    @Test
    void aSecondActiveKeyForTheSamePersonIsRefusedByTheDatabase() {
        JdbcTemplate jdbc = PgTestDb.fresh("usergatewaykeyu");
        PgGatewayUserKeyStore store = new PgGatewayUserKeyStore(jdbc);
        TenantContext.run("acme", () -> {
            store.save(new GatewayUserKey("k1", "u1", "h1", T0, null, null, null));
            assertThatThrownBy(() -> store.save(new GatewayUserKey("k2", "u1", "h2", T0, null, null, null)))
                    .isInstanceOf(RuntimeException.class);
        });
    }
}
