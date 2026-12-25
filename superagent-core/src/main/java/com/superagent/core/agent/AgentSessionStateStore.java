package com.superagent.core.agent;

import java.time.Instant;
import java.util.Optional;

/** Stores an agent's session bookkeeping, one row per agent. Deleted rows stay for audit. */
public interface AgentSessionStateStore {

    Optional<AgentSessionState> find(String agentId);

    AgentSessionState save(AgentSessionState state);

    void softDelete(String agentId, String by, String reason, Instant at);
}
