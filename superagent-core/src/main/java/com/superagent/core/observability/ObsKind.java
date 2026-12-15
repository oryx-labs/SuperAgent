package com.superagent.core.observability;

/** What one span covers. Names line up with the design doc's timeline. */
public enum ObsKind {
    QUEUE,
    SCHEDULE,
    WORKER,
    CLI_START,
    MODEL,
    TOOL,
    MCP,
    FILE,
    REVIEW,
    CHECK,
    HUMAN_WAIT,
    RETRY,
    DELIVER,
    HTTP,
    DB
}
