package com.superagent.core.auth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Failed sign-in attempts, per company and subject, in the database: every router counts the same failures, so a lock
 * holds wherever the next attempt lands (docs/prd/superagent-cluster.html §13). Subjects are a username (password
 * sign-in) or a user id (second factor), told apart by {@code kind}.
 */
public interface AuthAttemptStore {

    /** Recent failures (newest last) and, when locked, until when. */
    record Attempt(List<Instant> failures, Instant lockedUntil) {
        public static final Attempt NONE = new Attempt(List.of(), null);
    }

    Optional<Attempt> find(String companyId, String kind, String subject);

    /**
     * Reads the subject's attempts, applies {@code change} and saves the result — atomically (the row is locked, so
     * two routers failing at once both count). Returning {@code null} from {@code change} clears the row. Returns the
     * saved state (or {@link Attempt#NONE} after a clear).
     */
    Attempt update(String companyId, String kind, String subject, UnaryOperator<Attempt> change);

    /** Drops the subject's row. */
    void clear(String companyId, String kind, String subject);
}
