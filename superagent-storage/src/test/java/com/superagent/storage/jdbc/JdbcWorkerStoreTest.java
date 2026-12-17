package com.superagent.storage.jdbc;

import com.superagent.core.worker.Worker;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The platform's Workers, found by credential; the old company Workers' table is replaced; many registration tokens, each disabled on its own. */
class JdbcWorkerStoreTest {


    /** The one token of before becomes one of many, still working for Workers that haven't registered yet. */

    /** v0.4 §7: an employee's own computer is theirs, in their company; a binding code binds one, and only in time. */
    @Test
    void aPersonalWorkerIsItsOwnersAndABindingCodeIsUsedOnce() {
        JdbcTemplate jdbc = PgTestDb.fresh("worker");
        JdbcWorkerStore store = new JdbcWorkerStore(jdbc);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        store.create(new Worker("p1", Worker.Kind.PERSONAL, "ada-mac", "none", 2, Worker.State.ONLINE, "1.14", "{}", now, now,
                "acme", "ada"), "e".repeat(64));
        store.create(new Worker("s1", Worker.Kind.SHARED, "build", "bwrap", 4, Worker.State.ONLINE, "1.14", "{}", now, now),
                "f".repeat(64));
        assertThat(store.find("p1").orElseThrow().ownerId()).isEqualTo("ada");
        assertThat(store.ownedBy("acme", "ada")).extracting(Worker::id).containsExactly("p1");
        assertThat(store.ownedBy("beta", "ada")).as("another company's ada").isEmpty();

        JdbcWorkerBindingStore codes = new JdbcWorkerBindingStore(jdbc);
        com.superagent.core.tenant.TenantContext.run("acme", () -> {
            codes.add("1".repeat(64), "ada", now.plusSeconds(900));
            codes.add("2".repeat(64), "bob", now.minusSeconds(1));
        });
        assertThat(codes.find("1".repeat(64), now)).get().satisfies(b -> {
            assertThat(b.userId()).isEqualTo("ada");
            assertThat(b.companyId()).isEqualTo("acme");
        });
        assertThat(codes.find("2".repeat(64), now)).as("expired").isEmpty();
        assertThat(codes.take("1".repeat(64))).isTrue();
        assertThat(codes.take("1".repeat(64))).as("used once").isFalse();
        assertThat(codes.find("1".repeat(64), now)).isEmpty();
    }

    @Test
    void runLocationsAreKeptPerCompanyAnExplicitCloudToo() {
        JdbcTemplate jdbc = PgTestDb.fresh("runon");
        JdbcRunLocationStore store = new JdbcRunLocationStore(jdbc);
        com.superagent.core.tenant.TenantContext.run("acme", () -> {
            store.setForAgent("ada", "a1", "my_computer");
            store.setForTask("t1", "my_computer");
            assertThat(store.ofAgent("ada", "a1")).contains("my_computer");
            assertThat(store.ofTask("t1")).contains("my_computer");
            // The company's default may be their computer: a choice of the cloud is theirs, kept as such.
            store.setForAgent("ada", "a1", "cloud");
            assertThat(store.ofAgent("ada", "a1")).contains("cloud");
            store.setForAgent("ada", "a1", null);
            assertThat(store.ofAgent("ada", "a1")).as("no choice: the company's default").isEmpty();
        });
        com.superagent.core.tenant.TenantContext.run("beta", () -> assertThat(store.ofTask("t1")).isEmpty());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_location", Integer.class)).isZero();
    }
}
