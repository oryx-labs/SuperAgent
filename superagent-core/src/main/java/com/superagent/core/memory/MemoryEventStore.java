package com.superagent.core.memory;

import java.util.List;

/** The audit trail of a scope's memory changes. */
public interface MemoryEventStore {

    void append(MemoryEvent event);

    List<MemoryEvent> recent(MemoryScope scope, String scopeId, int limit);
}
