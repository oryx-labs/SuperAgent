package com.superagent.core.observability;

/** How a trace or span ended. RUNNING while it is open. */
public enum ObsStatus {
    RUNNING,
    OK,
    ERROR,
    CANCELLED
}
