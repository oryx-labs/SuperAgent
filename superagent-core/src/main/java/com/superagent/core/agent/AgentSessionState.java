package com.superagent.core.agent;

import java.time.Instant;

/**
 * The bookkeeping of an agent's current CLI session, apart from its memory: {@code summarizedUntil} (messages at or
 * before this have been distilled), {@code lastModel} (a different model means a new session), and
 * {@code sessionFailures} (consecutive failed turns; network-type errors don't count).
 */
public record AgentSessionState(String agentId, Instant summarizedUntil, String lastModel, int sessionFailures,
                                Instant updatedAt) {

    public AgentSessionState summarizedTo(Instant until) {
        return new AgentSessionState(agentId, until, lastModel, sessionFailures, Instant.now());
    }

    public AgentSessionState withLastModel(String model) {
        return new AgentSessionState(agentId, summarizedUntil, model, sessionFailures, Instant.now());
    }

    public AgentSessionState withSessionFailures(int failures) {
        return new AgentSessionState(agentId, summarizedUntil, lastModel, failures, Instant.now());
    }
}
