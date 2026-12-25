package com.superagent.core.memory;

import java.time.Instant;
import java.util.List;

/** The digests of one scope's conversations: what was condensed before facts were drawn from it. Deleted rows stay for audit. */
public interface MemoryDigestStore {

    MemoryDigest save(MemoryDigest digest);

    /** Newest first, for the "提炼记录" tab. */
    List<MemoryDigest> list(MemoryScope scope, String scopeId, int limit);

    /** Oldest first: digests whose facts have not been written yet, retried even without new messages. */
    List<MemoryDigest> pendingMerge(MemoryScope scope, String scopeId);

    void markProduced(MemoryScope scope, String scopeId, List<String> ids);

    void softDeleteAll(MemoryScope scope, String scopeId, String by, String reason, Instant at);
}
