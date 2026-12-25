package com.superagent.core.security;

import java.time.Instant;

/** How many actions one (agent, user) pair took in a window, split by what they did and how it went. */
public record AgentActionStats(String agentId, String userId, int total, int writes, int reads, int blocked,
                               int failed, int confirmed, Instant lastAt) {
}
