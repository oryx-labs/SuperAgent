package com.superagent.core.worker;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Long-lived tokens an employee makes on their "My computer" page to connect their own computers as personal Workers.
 * A token works for more than one computer and until its owner deletes it. Only its hash is kept. Found by hash alone
 * when a computer connects (it has no company yet): the row says whose it is.
 */
public interface PersonalWorkerTokenStore {

    /** A new token in the current company. */
    void add(PersonalWorkerToken token);

    /** Found by its hash, whoever it belongs to. */
    Optional<PersonalWorkerToken> findByHash(String tokenHash);

    /** Employee {@code userId}'s tokens in the current company, newest first. */
    List<PersonalWorkerToken> list(String userId);

    /** One of employee {@code userId}'s tokens in the current company. */
    Optional<PersonalWorkerToken> find(String id, String userId);

    /** When it was last used to register a computer. */
    void used(String id, Instant at);

    /** Removes one of employee {@code userId}'s tokens; false when there is no such one of theirs. */
    boolean delete(String id, String userId);

    /** Removes all of employee {@code userId}'s tokens in {@code companyId} (they left). */
    void deleteAll(String companyId, String userId);
}
