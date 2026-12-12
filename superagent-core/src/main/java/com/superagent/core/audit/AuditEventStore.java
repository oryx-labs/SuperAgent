package com.superagent.core.audit;

import java.time.Instant;
import java.util.List;

/** A company's audit trail: appended to as actions happen, listed back for administrators (scoped by tenant). */
public interface AuditEventStore {

    void append(AuditEvent event);

    /** Newest first, with the number of rows the query matches. */
    AuditPage query(AuditQuery query);

    /**
     * Up to {@code limit} matching events, newest first, for an administrator's export. Stores that can go past the
     * paged query's cap override this; the default keeps that cap.
     */
    default List<AuditEvent> export(AuditQuery query, int limit) {
        return query(query).items();
    }

    /**
     * Retention: deletes events older than {@code cutoff} and returns how many went. A store that keeps everything
     * leaves this alone; the trace itself is append-only (nothing updates or deletes through the API).
     */
    default int deleteBefore(Instant cutoff) {
        return 0;
    }

    record AuditPage(List<AuditEvent> items, long total, int page, int size) {
    }
}
