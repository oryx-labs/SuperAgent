package com.superagent.storage.jdbc;

import com.superagent.core.worker.Worker;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The platform's Workers, found by credential; the old company Workers' table is replaced; many registration tokens, each disabled on its own. */
class JdbcWorkerStoreTest {

    @Test
    void aWorkerIsFoundByItsCredentialAndTheOldCompanyTableIsReplaced() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:worker-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE worker (company_id VARCHAR(64), id VARCHAR(64), token_hash CHAR(64))");
        jdbc.update("INSERT INTO worker VALUES ('acme', 'old', 'x')");
        JdbcWorkerStore store = new JdbcWorkerStore(jdbc);
        assertThat(store.list()).isEmpty();

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        store.create(new Worker("w1", Worker.Kind.SHARED, "build-01", "bwrap", 4, Worker.State.ONLINE, "1.6", "{}", now, now),
                "a".repeat(64));
        assertThat(store.byCredentialHash("a".repeat(64)).orElseThrow().id()).isEqualTo("w1");
        assertThat(store.byCredentialHash("b".repeat(64))).isEmpty();
        store.registered("w1", "build-02", "none", 8, "1.7", "{\"os\":\"linux\"}", now.plusSeconds(5));
        store.setState("w1", Worker.State.DRAINING);
        Worker w = store.find("w1").orElseThrow();
        assertThat(w).isEqualTo(new Worker("w1", Worker.Kind.SHARED, "build-02", "none", 8, Worker.State.DRAINING, "1.7",
                "{\"os\":\"linux\"}", now.plusSeconds(5), now));

        com.superagent.core.tenant.TenantContext.run(com.superagent.core.tenant.Company.DEFAULT_ID, () -> {
            assertThat(store.registrationTokens()).isEmpty();
            store.createRegistrationToken(new com.superagent.core.worker.RegistrationToken("t1", "Default", "c".repeat(64),
                    false, "root", now, null, com.superagent.core.tenant.Company.DEFAULT_ID));
            store.createRegistrationToken(new com.superagent.core.worker.RegistrationToken("t2", "CI", "d".repeat(64),
                    false, "root", now.plusSeconds(1), null, com.superagent.core.tenant.Company.DEFAULT_ID));
            assertThat(store.registrationTokens()).extracting(com.superagent.core.worker.RegistrationToken::id)
                    .containsExactly("t1", "t2");
            assertThat(store.enabledRegistrationTokenByHash("c".repeat(64))).isPresent();
            store.updateRegistrationToken("t1", "Renamed", true);
            assertThat(store.registrationToken("t1").orElseThrow().name()).isEqualTo("Renamed");
            assertThat(store.enabledRegistrationTokenByHash("c".repeat(64))).as("disabled: can't register").isEmpty();
            store.registrationTokenUsed("t2", now.plusSeconds(3));
            assertThat(store.registrationToken("t2").orElseThrow().lastUsedAt()).isEqualTo(now.plusSeconds(3));
        });
        new JdbcWorkerStore(jdbc); // started again: kept
        assertThat(store.list()).hasSize(1);
        com.superagent.core.tenant.TenantContext.run(com.superagent.core.tenant.Company.DEFAULT_ID, () ->
                assertThat(store.registrationTokens()).hasSize(2));
    }

    /** The one token of before becomes one of many, still working for Workers that haven't registered yet. */
    @Test
    void theRegistrationTokenOfBeforeIsKeptAsOneOfTheTokens() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:worker-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE worker_registration_token (id VARCHAR(16) NOT NULL PRIMARY KEY, token_hash CHAR(64) "
                + "NOT NULL, created_by VARCHAR(128) NOT NULL, created_at DATETIME(3) NOT NULL)");
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbc.update("INSERT INTO worker_registration_token VALUES ('shared', ?, 'root', ?)", "a".repeat(64),
                java.sql.Timestamp.from(now));
        JdbcWorkerStore store = new JdbcWorkerStore(jdbc);
        com.superagent.core.tenant.TenantContext.run(com.superagent.core.tenant.Company.DEFAULT_ID, () -> {
            assertThat(store.enabledRegistrationTokenByHash("a".repeat(64))).as("still works").isPresent()
                    .get().satisfies(t -> {
                        assertThat(t.id()).isEqualTo("legacy-shared");
                        assertThat(t.createdAt()).isEqualTo(now);
                    });
            assertThat(store.registrationTokens()).hasSize(1);
        });
    }

    /** v0.4 §7: an employee's own computer is theirs, in their company; a binding code binds one, and only in time. */
    @Test
    void aPersonalWorkerIsItsOwnersAndABindingCodeIsUsedOnce() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:worker-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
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
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:runon-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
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
