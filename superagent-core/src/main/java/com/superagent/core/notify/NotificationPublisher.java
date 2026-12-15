package com.superagent.core.notify;

/**
 * How modules report something without depending on the notify module (which sits above them): they inject this
 * interface, and the notify module supplies the implementation. Implementations must not fail the caller's work:
 * an alert that cannot be recorded is logged, not thrown.
 */
public interface NotificationPublisher {

    void publish(NotificationMessage message);

    /**
     * The condition behind {@code fingerprint} has gone away. Closing an alert that is not firing is a no-op.
     */
    default void resolve(String fingerprint, String body) {
    }
}
