package com.superagent.core.memory;

import java.util.Optional;

/** One summary per scope: what a new session reads instead of the whole fact list. */
public interface MemorySummaryStore {

    Optional<MemorySummary> find(MemoryScope scope, String scopeId);

    MemorySummary save(MemorySummary summary);

    void delete(MemoryScope scope, String scopeId);
}
