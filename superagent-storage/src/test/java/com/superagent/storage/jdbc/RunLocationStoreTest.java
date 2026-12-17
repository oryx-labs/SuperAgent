package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;

/** A choice of where to run is kept per person and agent (or per task), replaced in place, and cleared by null. */
@ExtendWith(InCompany.class)
class RunLocationStoreTest {

    @Test
    void choicesAreReplacedAndClearedInTheirCompany() {
        JdbcRunLocationStore store = new JdbcRunLocationStore(PgTestDb.fresh("runloc"));

        store.setForAgent("u1", "a1", "my_computer");
        store.setForAgent("u1", "a1", "cloud"); // the cloud too may differ from the company's default
        assertThat(store.ofAgent("u1", "a1")).contains("cloud");
        assertThat(store.ofAgent("u2", "a1")).isEmpty();
        store.setForAgent("u1", "a1", null);
        assertThat(store.ofAgent("u1", "a1")).isEmpty();

        store.setForTask("t1", "my_computer");
        store.setForTask("t1", "my_computer");
        assertThat(store.ofTask("t1")).contains("my_computer");
        TenantContext.run(InCompany.OTHER, () -> assertThat(store.ofTask("t1")).isEmpty());
        store.setForTask("t1", " ");
        assertThat(store.ofTask("t1")).isEmpty();
    }
}
