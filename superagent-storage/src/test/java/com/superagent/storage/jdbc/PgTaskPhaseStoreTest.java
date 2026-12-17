package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Round-trips the phase JSON through {@link PgTaskPhaseStore} on PostgreSQL. */
@ExtendWith(InCompany.class)
class PgTaskPhaseStoreTest {

    private static JdbcTemplate db() {
        return PgTestDb.fresh("phase");
    }

    @Test
    void savesUpsertsAndDeletes() {
        PgTaskPhaseStore store = new PgTaskPhaseStore(db());

        assertThat(store.findPhasesJson("t1")).isEmpty();

        store.save("t1", "[{\"key\":\"prd\"}]");
        assertThat(store.findPhasesJson("t1")).contains("[{\"key\":\"prd\"}]");

        store.save("t1", "[{\"key\":\"prd\"},{\"key\":\"dev\"}]"); // upsert, not duplicate row
        assertThat(store.findPhasesJson("t1")).contains("[{\"key\":\"prd\"},{\"key\":\"dev\"}]");

        store.delete("t1");
        assertThat(store.findPhasesJson("t1")).isEmpty();
    }

    @Test
    void phasesArePerCompany() {
        PgTaskPhaseStore store = new PgTaskPhaseStore(db());
        store.save("t1", "[\"ours\"]");

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.findPhasesJson("t1")).isEmpty();
            store.save("t1", "[\"theirs\"]");
            store.delete("t1");
        });

        assertThat(store.findPhasesJson("t1")).contains("[\"ours\"]");
    }
}
