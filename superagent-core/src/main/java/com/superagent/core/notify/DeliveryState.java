package com.superagent.core.notify;

/** Where one notification's delivery to one channel stands. */
public enum DeliveryState {
    /** Waiting for its next attempt. */
    PENDING,
    /** Held by a silence window; it goes out when the window ends. */
    HELD,
    /** Taken by one delivery worker until its lease runs out; another worker may take it over after that. */
    SENDING,
    SENT,
    FAILED
}
