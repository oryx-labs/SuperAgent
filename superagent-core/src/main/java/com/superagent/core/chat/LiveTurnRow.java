package com.superagent.core.chat;

import java.time.Instant;

/**
 * A chat turn in progress, as other routers see it (docs/prd/superagent-cluster.html §7): which router runs it, who
 * started it, and what it has said so far. Kept in {@code live_turn} while it runs (and a short while after, for a
 * reconnect to replay).
 */
public record LiveTurnRow(String sessionId, String agentId, String ownerNode, String userId, String byName,
                          String state, String text, String activity, Instant startedAt, Instant updatedAt) {

    public static final String RUNNING = "running";
    public static final String DONE = "done";

    public boolean running() {
        return RUNNING.equals(state);
    }
}
