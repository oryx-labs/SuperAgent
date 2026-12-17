package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgSyncEvent;
import com.superagent.core.org.OrgSyncEventStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

/** Directory change notifications ({@code org_sync_event}): one row per handled event, for idempotency. */
public class PgOrgSyncEventStore implements OrgSyncEventStore {

    private final JdbcTemplate jdbc;

    public PgOrgSyncEventStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** False when the event was handled before. No error is raised for that, so a surrounding transaction survives. */
    @Override
    public boolean add(OrgSyncEvent event) {
        return jdbc.update("INSERT INTO org_sync_event (company_id, provider, event_id, event_type, received_at)"
                        + " VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
                TenantSchema.company(), event.provider(), event.eventId(), event.eventType(),
                PgTime.ts(event.receivedAt())) == 1;
    }

    @Override
    public void pruneBefore(Instant cutoff) {
        if (cutoff == null) {
            return;
        }
        jdbc.update("DELETE FROM org_sync_event WHERE company_id = ? AND received_at < ?",
                TenantSchema.company(), PgTime.ts(cutoff));
    }
}
