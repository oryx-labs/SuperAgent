package com.superagent.core.memory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The facts of one scope at a time; every call is within one company (tenant context). Default reads leave out deleted rows. */
public interface MemoryFactStore {

    Optional<MemoryFact> find(String id);

    /** The scope's facts, newest first within a category; {@code activeOnly} leaves out superseded and deleted ones. */
    List<MemoryFact> list(MemoryScope scope, String scopeId, boolean activeOnly);

    /** Active facts of one scope across every scope id in the company (agent facts of all agents, say), bounded. */
    List<MemoryFact> listAll(MemoryScope scope, int limit);

    MemoryFact save(MemoryFact fact);

    /** Marks the fact deleted (when, by whom, why); a row already marked keeps its first mark. */
    void softDelete(String id, String by, String reason, Instant at);

    int countActive(MemoryScope scope, String scopeId);

    /** Text search over the scope's active facts, for when the knowledge index isn't there: all words, else any word. */
    List<MemoryFact> search(MemoryScope scope, String scopeId, String query, int limit);

    /** Facts of a scope untouched since {@code before}, oldest first: task memory is cleaned up after a while. */
    List<MemoryFact> stale(MemoryScope scope, Instant before, int limit);

    /** Superseded or deleted facts older than {@code before} (their retention ran out), oldest first, any scope. */
    List<MemoryFact> inactiveBefore(Instant before, int limit);

    /** Records one use: a hit from memory_search or an automatic injection (the quality signal cleanup reads). */
    void used(String id, Instant at);

    /** Trace read: every fact of the scope, deleted ones included with their delete marks. */
    List<MemoryFact> listIncludingDeleted(MemoryScope scope, String scopeId);
}
