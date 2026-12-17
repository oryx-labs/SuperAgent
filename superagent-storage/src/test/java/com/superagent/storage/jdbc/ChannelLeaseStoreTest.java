package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** One instance holds a channel's lease at a time; an expired lease is taken over. */
@ExtendWith(InCompany.class)
class ChannelLeaseStoreTest {

    private final PgChannelLeaseStore store = new PgChannelLeaseStore(PgTestDb.fresh("lease"));
    private final Instant now = Instant.parse("2026-12-16T10:00:00Z");

    @Test
    void oneInstanceHoldsTheChannelUntilTheLeaseExpires() {
        assertThat(store.acquire("feishu", "a", now, now.plusSeconds(60))).isEqualTo(1);
        assertThat(store.acquire("feishu", "b", now, now.plusSeconds(60))).as("still held").isZero();
        assertThat(store.owns("feishu", "a", now)).isTrue();
        assertThat(store.owns("feishu", "a", now, 1)).isTrue();
        assertThat(store.owns("feishu", "b", now)).isFalse();

        // The same instance taking it again bumps the version; an expired lease is taken over by another.
        assertThat(store.acquire("feishu", "a", now.plusSeconds(30), now.plusSeconds(90))).isEqualTo(2);
        assertThat(store.acquire("feishu", "b", now.plusSeconds(120), now.plusSeconds(180)))
                .as("a takeover is the next version, not a fresh 1").isEqualTo(3);
        assertThat(store.owns("feishu", "a", now.plusSeconds(120))).isFalse();
        assertThat(store.owns("feishu", "b", now.plusSeconds(120), 3)).isTrue();
        assertThat(store.renew("feishu", "b", now.plusSeconds(130), now.plusSeconds(240))).isTrue();
        assertThat(store.owns("feishu", "b", now.plusSeconds(200))).isTrue();
    }

    @Test
    void leasesArePerCompany() {
        store.acquire("feishu", "a", now, now.plusSeconds(60));
        TenantContext.run(InCompany.OTHER, () ->
                assertThat(store.acquire("feishu", "a", now, now.plusSeconds(60))).isEqualTo(1));
    }
}
