package com.superagent.storage.jdbc;

import com.superagent.core.sandbox.Sandbox;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(InCompany.class)
class PgSandboxStoreTest {

    private static Sandbox sandbox(String id, String kind, String owner) {
        Instant t = Instant.parse("2026-12-21T08:00:00Z");
        return new Sandbox(id, kind, owner, "acme/" + owner, null, null, Sandbox.STATUS_PROVISIONING, null, null,
                null, null, null, t, t);
    }

    @Test
    void savesUpsertsAndFindsByOwner() {
        PgSandboxStore store = new PgSandboxStore(PgTestDb.fresh("sandbox"));
        Instant t0 = Instant.parse("2026-12-21T08:00:00Z");

        assertThat(store.findFor(Sandbox.KIND_PERSONAL, "u1")).isEmpty();
        store.save(sandbox("s1", Sandbox.KIND_PERSONAL, "u1"));
        Sandbox saved = store.findFor(Sandbox.KIND_PERSONAL, "u1").orElseThrow();
        assertThat(saved.status()).isEqualTo(Sandbox.STATUS_PROVISIONING);
        assertThat(saved.workerId()).isNull();

        store.save(saved.withWorker("w1", "docker", "ctr-1", "vol-1", t0).withStatus(Sandbox.STATUS_RUNNING, t0));
        Sandbox running = store.find("s1").orElseThrow();
        assertThat(running.status()).isEqualTo(Sandbox.STATUS_RUNNING);
        assertThat(running.workerId()).isEqualTo("w1");
        assertThat(running.containerRef()).isEqualTo("ctr-1");
        assertThat(running.volumeRef()).isEqualTo("vol-1");
        assertThat(running.lastStartedAt()).isEqualTo(t0);
        assertThat(store.list()).hasSize(1);
        assertThat(store.listByWorker("w1")).hasSize(1);

        store.delete("s1");
        assertThat(store.find("s1")).isEmpty();
    }

    @Test
    void sandboxesArePerCompany() {
        PgSandboxStore store = new PgSandboxStore(PgTestDb.fresh("sandbox-tenant"));
        store.save(sandbox("s1", Sandbox.KIND_PROJECT, "p1"));

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.list()).isEmpty();
            assertThat(store.find("s1")).isEmpty();
            store.save(sandbox("s2", Sandbox.KIND_PROJECT, "p1"));
        });

        assertThat(store.list()).extracting(Sandbox::id).containsExactly("s1");
    }

    @Test
    void usageAccumulatesRunningSecondsAndKeepsLargestDisk() {
        PgSandboxUsageStore store = new PgSandboxUsageStore(PgTestDb.fresh("sandbox-usage"));
        LocalDate day = LocalDate.parse("2026-12-21");
        Instant t = Instant.parse("2026-12-21T08:00:00Z");

        store.add("s1", day, 60, 100, t);
        store.add("s1", day, 30, 250, t.plusSeconds(60));
        store.add("s1", day, 10, 200, t.plusSeconds(120));

        assertThat(store.list("s1")).singleElement().satisfies(u -> {
            assertThat(u.runningSeconds()).isEqualTo(100);
            assertThat(u.diskMb()).isEqualTo(250);
        });
        assertThat(store.listByDay(day)).hasSize(1);
    }
}
