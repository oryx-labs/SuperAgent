package com.superagent.core.memory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The facts of one scope at a time; every call is within one company (tenant context). */
public interface MemoryFactStore {

    Optional<MemoryFact> find(String id);

    /** The scope's facts, newest first within a category; {@code activeOnly} leaves out superseded and deleted ones. */
    List<MemoryFact> list(MemoryScope scope, String scopeId, boolean activeOnly);

    /** Active facts of one scope across every scope id in the company (agent facts of all agents, say), bounded. */
    List<MemoryFact> listAll(MemoryScope scope, int limit);

    MemoryFact save(MemoryFact fact);

    void delete(String id);

    int countActive(MemoryScope scope, String scopeId);

    /** Text search over the scope's active facts, for when the knowledge index isn't there: all words, else any word. */
    List<MemoryFact> search(MemoryScope scope, String scopeId, String query, int limit);

    /** Facts of a scope untouched since {@code before}, oldest first: task memory is cleaned up after a while. */
    List<MemoryFact> stale(MemoryScope scope, Instant before, int limit);

    /** Superseded or deleted facts older than {@code before} (their retention ran out), oldest first, any scope. */
    List<MemoryFact> inactiveBefore(Instant before, int limit);

    /** Records one use: a hit from memory_search or an automatic injection (the quality signal cleanup reads). */
    void used(String id, Instant at);
}
