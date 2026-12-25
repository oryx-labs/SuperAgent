package com.superagent.core.security;

import java.time.Instant;

/** Narrows agent actions: [from, to), any of the equals filters (null = any), and a page (1-based). */
public record AgentActionQuery(Instant from, Instant to, String user, String agentId, String system, String outcome,
                               String access, String tool, int page, int size) {

    public AgentActionQuery {
        page = Math.max(1, page);
        size = Math.max(1, Math.min(size, 200));
    }

    /** The same filters without the page (for counting). */
    public AgentActionQuery unpaged() {
        return new AgentActionQuery(from, to, user, agentId, system, outcome, access, tool, 1, 1);
    }
}
