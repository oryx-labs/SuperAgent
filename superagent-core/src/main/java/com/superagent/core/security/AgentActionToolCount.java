package com.superagent.core.security;

import java.time.Instant;

/** How many times an agent hit the same (system, tool, outcome, reason) in a window: "repeatedly refused". */
public record AgentActionToolCount(String agentId, String system, String tool, String outcome, String reason,
                                   int count, Instant lastAt) {
}
