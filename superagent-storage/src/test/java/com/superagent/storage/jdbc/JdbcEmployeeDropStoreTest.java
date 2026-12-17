package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Who left and when, per company: what a Worker away at the time is told. */
class JdbcEmployeeDropStoreTest {

    @Test
    void thoseWhoLeftSinceATimeInTheirCompany() {
        JdbcTemplate jdbc = PgTestDb.fresh("drop");
        JdbcEmployeeDropStore store = new JdbcEmployeeDropStore(jdbc);
        Instant t = Instant.parse("2026-12-05T10:00:00Z");

        TenantContext.run("acme", () -> {
            store.add("u-1", t);
            store.add("u-2", t.plusSeconds(3600));
            store.add("u-1", t.plusSeconds(7200)); // disabled, enabled, disabled again: the latest counts
            assertThat(store.since(t.plusSeconds(60))).containsExactly("u-2", "u-1");
            assertThat(store.since(t.plusSeconds(9000))).isEmpty();
        });
        TenantContext.run("other", () -> assertThat(store.since(t)).as("another company's").isEmpty());
        assertThatThrownBy(() -> store.since(t)).as("no company, no query").isInstanceOf(RuntimeException.class);
    }
}
