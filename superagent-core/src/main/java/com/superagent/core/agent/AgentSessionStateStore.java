package com.superagent.core.agent;

import java.util.Optional;

/** Stores an agent's session bookkeeping, one row per agent. */
public interface AgentSessionStateStore {

    Optional<AgentSessionState> find(String agentId);

    AgentSessionState save(AgentSessionState state);

    void delete(String agentId);
}
