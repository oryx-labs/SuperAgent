package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgSyncConflict;
import com.superagent.core.org.OrgSyncEvent;
import com.superagent.core.org.OrgSyncRun;
import com.superagent.core.org.PendingMember;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Directory sync bookkeeping on PostgreSQL: saves replace in place, events are taken once, companies stay apart. */
@ExtendWith(InCompany.class)
class OrgSyncStoresTest {

    private final JdbcTemplate db = PgTestDb.fresh("orgsync");
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @Test
    void conflictsAndPendingMembersAreReplacedInPlace() {
        PgOrgSyncConflictStore conflicts = new PgOrgSyncConflictStore(db);
        conflicts.save(new OrgSyncConflict("c1", "feishu", "phone", "ext-1", "Ada", "same phone", "open", null, null,
                now, now));
        conflicts.save(new OrgSyncConflict("c1", "feishu", "phone", "ext-1", "Ada", "same phone", "resolved", "keep",
                "admin", now, now.plusSeconds(5)));
        assertThat(conflicts.list()).singleElement().satisfies(c -> {
            assertThat(c.status()).isEqualTo("resolved");
            assertThat(c.updatedAt()).isEqualTo(now.plusSeconds(5));
        });
        assertThat(conflicts.findOpen("feishu", "phone", "ext-1")).isEmpty();

        PgPendingMemberStore pending = new PgPendingMemberStore(db);
        pending.save(new PendingMember("p1", "feishu", "ext-2", "Bob", null, null, List.of("d1", "d2"), null, now, now));
        pending.save(new PendingMember("p1", "feishu", "ext-2", "Bob B.", "+8613800000002", "Eng", List.of("d1"),
                "ext-1", now, now.plusSeconds(1)));
        assertThat(pending.findByExternalId("feishu", "ext-2")).hasValueSatisfying(m -> {
            assertThat(m.name()).isEqualTo("Bob B.");
            assertThat(m.departmentExternalIds()).containsExactly("d1");
        });
        pending.deleteExceptProvider("feishu");
        assertThat(pending.list()).hasSize(1);

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(conflicts.list()).isEmpty();
            assertThat(pending.list()).isEmpty();
        });
    }

    @Test
    void anEventIsTakenOnceAndRunsListNewestFirst() {
        PgOrgSyncEventStore events = new PgOrgSyncEventStore(db);
        assertThat(events.add(new OrgSyncEvent("feishu", "ev-1", "user.updated", now))).isTrue();
        assertThat(events.add(new OrgSyncEvent("feishu", "ev-1", "user.updated", now))).isFalse();
        TenantContext.run(InCompany.OTHER, () ->
                assertThat(events.add(new OrgSyncEvent("feishu", "ev-1", "user.updated", now))).isTrue());
        events.pruneBefore(now.plusSeconds(1));
        assertThat(events.add(new OrgSyncEvent("feishu", "ev-1", "user.updated", now))).isTrue(); // pruned: new again

        PgOrgSyncRunStore runs = new PgOrgSyncRunStore(db);
        runs.save(new OrgSyncRun("r1", "feishu", now.minusSeconds(60), now.minusSeconds(50), "ok", 3, 1, 0, 0, null));
        runs.save(new OrgSyncRun("r2", "feishu", now, now.plusSeconds(5), "failed", 0, 0, 0, 0, "timeout"));
        assertThat(runs.recent(10)).extracting(OrgSyncRun::id).containsExactly("r2", "r1");
        assertThat(runs.recent(10).get(0).startedAt()).isEqualTo(now);
    }
}
