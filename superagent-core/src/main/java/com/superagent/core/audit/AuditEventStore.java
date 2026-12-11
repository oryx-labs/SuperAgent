package com.superagent.core.audit;

import java.util.List;

/** A company's audit trail: appended to as actions happen, listed back for administrators (scoped by tenant). */
public interface AuditEventStore {

    void append(AuditEvent event);

    /** Newest first, with the number of rows the query matches. */
    AuditPage query(AuditQuery query);

    record AuditPage(List<AuditEvent> items, long total, int page, int size) {
    }
}
