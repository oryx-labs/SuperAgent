package com.superagent.core.security;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** External operations with side effects, kept per company with row-level security. */
public interface ProtectedOperationStore {

    void insert(ProtectedOperation op);

    Optional<ProtectedOperation> find(String id);

    /** The row for a task's stable operation key, if it was recorded before (a retry reuses it). */
    Optional<ProtectedOperation> findByKey(String operationKey);

    /**
     * Moves the row to {@code to} only if it is currently in one of {@code from} (a conditional update: exactly one
     * caller wins the transition). Returns whether this caller moved it.
     */
    boolean transition(String id, java.util.Set<String> from, String to, String approval, String externalId,
                       String result, Instant now);

    /** EXECUTING rows last updated before {@code cutoff} left for {@code to} (usually UNKNOWN). */
    List<ProtectedOperation> expire(String cutoff, Instant now);
}
