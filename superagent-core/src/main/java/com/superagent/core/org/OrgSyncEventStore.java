package com.superagent.core.org;

import java.time.Instant;

/** Which directory change notifications have already been handled, so a redelivered one does not sync again. */
public interface OrgSyncEventStore {

    /** Records the event; false when the same event (provider + id) was already seen in this company. */
    boolean add(OrgSyncEvent event);

    /** Drops notifications older than {@code cutoff}; they only ever triggered a sync. */
    void pruneBefore(Instant cutoff);
}
