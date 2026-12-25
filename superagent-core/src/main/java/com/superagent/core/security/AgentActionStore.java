package com.superagent.core.security;

import java.time.Instant;
import java.util.List;

/** Persistence of agent actions (append-only, per company; the JDBC store is in superagent-storage). */
public interface AgentActionStore {

    void append(AgentAction action);

    /** Newest first, narrowed by the query's filters, one page at a time. */
    List<AgentAction> query(AgentActionQuery query);

    long count(AgentActionQuery query);

    /** Counts per (agent, user) in the window; null filters = everyone. */
    List<AgentActionStats> stats(Instant from, Instant to, String user, String agentId);

    /** Counts per (agent, system, tool, outcome, reason) for the given outcomes; null outcomes = all. */
    List<AgentActionToolCount> toolCounts(Instant from, Instant to, java.util.Set<String> outcomes, String user,
                                          String agentId);

    /** Counts per (system, access, outcome) in the window; null filters = everyone. */
    List<AgentActionSystemCount> systemCounts(Instant from, Instant to, String user, String agentId);

    /** Drops actions older than {@code cutoff}; returns how many went. */
    int deleteBefore(Instant cutoff);
}
