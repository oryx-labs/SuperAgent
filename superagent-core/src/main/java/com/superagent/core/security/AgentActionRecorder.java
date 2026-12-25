package com.superagent.core.security;

/**
 * Records what an agent did on an outside system. Implementations must never block or fail the run they record:
 * they queue and write asynchronously (a full queue drops and counts the drop).
 */
public interface AgentActionRecorder {

    void record(AgentAction action);

    /** Actions dropped because the queue was full (0 when nothing was dropped). */
    default long dropped() {
        return 0;
    }

    /** A recorder that writes nothing (tests, modules without one wired). */
    AgentActionRecorder NONE = action -> {
    };
}
