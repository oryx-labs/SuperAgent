package com.superagent.storage.jdbc;

import com.superagent.core.org.OrgSyncEvent;
import com.superagent.core.org.OrgSyncEventStore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** MySQL directory change notifications ({@code org_sync_event}): one row per handled event, for idempotency. */
public class MysqlOrgSyncEventStore implements OrgSyncEventStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS org_sync_event (
              company_id  VARCHAR(64)  NOT NULL,
              provider    VARCHAR(32)  NOT NULL,
              event_id    VARCHAR(190) NOT NULL,
              event_type  VARCHAR(64),
              received_at DATETIME(3)  NOT NULL,
              PRIMARY KEY (company_id, provider, event_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;

    private final JdbcTemplate jdbc;

    public MysqlOrgSyncEventStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, DDL);
    }

    @Override
    public boolean add(OrgSyncEvent event) {
        try {
            jdbc.update("INSERT INTO org_sync_event (company_id, provider, event_id, event_type, received_at)"
                            + " VALUES (?, ?, ?, ?, ?)",
                    TenantSchema.company(), event.provider(), event.eventId(), event.eventType(),
                    LocalDateTime.ofInstant(event.receivedAt(), ZoneOffset.UTC));
            return true;
        } catch (DuplicateKeyException alreadySeen) {
            return false;
        }
    }

    @Override
    public void pruneBefore(Instant cutoff) {
        if (cutoff == null) {
            return;
        }
        jdbc.update("DELETE FROM org_sync_event WHERE company_id = ? AND received_at < ?",
                TenantSchema.company(), LocalDateTime.ofInstant(cutoff, ZoneOffset.UTC));
    }
}
