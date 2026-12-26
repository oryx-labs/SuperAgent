package com.superagent.storage.jdbc;

import com.superagent.core.apitoken.ApiToken;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(InCompany.class)
class ApiTokenStoreTest {

    @Test
    void createsFindsListsAndUpdates() {
        JdbcApiTokenStore store = new JdbcApiTokenStore(PgTestDb.fresh("apitoken-" + UUID.randomUUID()));
        Instant t0 = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        ApiToken first = new ApiToken("t1", InCompany.ID, "ci", "hash1", "sa_at_abcd1234", "u1", "admin",
                t0, t0.plusSeconds(3600), null, null);
        ApiToken second = new ApiToken("t2", InCompany.ID, "ops", "hash2", "sa_at_efgh5678", "u2", "admin",
                t0.plusSeconds(1), null, null, null);
        ApiToken other = new ApiToken("t3", InCompany.OTHER, "beta", "hash3", "sa_at_ijkl9012", "u3", "admin",
                t0.plusSeconds(2), null, null, null);
        store.create(first);
        store.create(second);
        TenantContext.run(InCompany.OTHER, () -> store.create(other));

        assertThat(store.findById("t1")).contains(first);
        assertThat(store.findByHash("hash2")).contains(second);
        assertThat(store.findByHash("missing")).isEmpty();
        assertThat(store.listByCompany(InCompany.ID)).containsExactly(second, first);

        Instant used = t0.plusSeconds(10);
        Instant revoked = t0.plusSeconds(20);
        ApiToken updated = first.usedAt(used).revoked(revoked);
        store.update(updated);
        assertThat(store.findById("t1")).contains(updated);

        TenantContext.run(InCompany.OTHER, () -> assertThat(store.listByCompany(InCompany.OTHER)).containsExactly(other));
    }
}
