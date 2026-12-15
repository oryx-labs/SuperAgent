package com.superagent.core.notify;

import java.time.Instant;
import java.util.Map;

/** A maintenance window: matching notifications are kept but held, and go out when it ends. */
public record NotificationSilence(
        String id,
        String source,
        Map<String, String> labels,
        Instant startsAt,
        Instant endsAt,
        String reason,
        String createdBy,
        Instant createdAt) {

    public NotificationSilence {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
    }

    public boolean active(Instant now) {
        return !now.isBefore(startsAt) && now.isBefore(endsAt);
    }

    public boolean matches(Notification n) {
        if (source != null && !source.isBlank() && !source.equals(n.source())) {
            return false;
        }
        for (Map.Entry<String, String> e : labels.entrySet()) {
            if (!e.getValue().equals(n.labels().get(e.getKey()))) {
                return false;
            }
        }
        return true;
    }
}
