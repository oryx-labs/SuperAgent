package com.superagent.core.notify;

/** How much attention a notification deserves; higher ranks are not routed below a channel's minimum. */
public enum NotificationSeverity {
    INFO,
    MINOR,
    MAJOR,
    CRITICAL;

    public boolean atLeast(NotificationSeverity other) {
        return other == null || rank() >= other.rank();
    }

    public int rank() {
        return ordinal();
    }

    /** Parses a stored / requested value; blank means {@link #INFO}. */
    public static NotificationSeverity of(String value) {
        if (value == null || value.isBlank()) {
            return INFO;
        }
        try {
            return valueOf(value.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return INFO;
        }
    }
}
