package com.superagent.core.auth;

import java.time.Instant;
import java.util.Optional;

/**
 * One-time OAuth / SSO handshake states in the database, so a callback that lands on any router finds the state the
 * router that started the sign-in saved (docs/prd/superagent-cluster.html §13). States are random and single-use:
 * {@link #take} removes the row as it returns it.
 *
 * <p>Kept platform-wide (no row-level security): the callback arrives signed out, before any company is known; the
 * row names the company. The state itself is the capability, as it was in the in-memory map.
 */
public interface OAuthStateStore {

    /** A handshake in progress: {@code kind} tells the services apart (sso / knowledge / connector). */
    record State(String state, String kind, String companyId, String payload, Instant expiresAt, Instant createdAt) {
    }

    void save(State state);

    /** Removes and returns the state of that kind, unless it is unknown or expired. */
    Optional<State> take(String kind, String state, Instant now);

    /** Drops every state that expired before {@code now}. */
    void prune(Instant now);
}
