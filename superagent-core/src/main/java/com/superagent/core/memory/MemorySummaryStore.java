package com.superagent.core.memory;

import java.time.Instant;
import java.util.Optional;

/** One summary per scope: what a new session reads instead of the whole fact list. Deleted rows stay for audit. */
public interface MemorySummaryStore {

    Optional<MemorySummary> find(MemoryScope scope, String scopeId);

    MemorySummary save(MemorySummary summary);

    void softDelete(MemoryScope scope, String scopeId, String by, String reason, Instant at);
}
