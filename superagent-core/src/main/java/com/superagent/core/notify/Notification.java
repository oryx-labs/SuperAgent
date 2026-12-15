package com.superagent.core.notify;

import java.time.Instant;
import java.util.Map;

/**
 * One thing worth telling people about, whether it is a notice or an alert.
 *
 * <p>An alert is identified by its {@code fingerprint}: while it is firing, a second report of the same
 * fingerprint bumps {@code count} and {@code lastAt} instead of creating another alert, and the resolved report
 * closes it. A notice has no fingerprint and is never resolved. {@code recipient} is the person it is for (a
 * quota alert, say); empty means the company's administrators.
 */
public record Notification(
        String id,
        NotificationKind kind,
        String source,
        NotificationSeverity severity,
        String title,
        String body,
        String link,
        Map<String, String> labels,
        String fingerprint,
        NotificationStatus status,
        String recipient,
        boolean inapp,
        int count,
        Instant firstAt,
        Instant lastAt,
        Instant resolvedAt) {

    public Notification {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        severity = severity == null ? NotificationSeverity.INFO : severity;
        status = status == null ? NotificationStatus.FIRING : status;
        firstAt = firstAt == null ? Instant.now() : firstAt;
        lastAt = lastAt == null ? firstAt : lastAt;
    }

    public boolean alert() {
        return kind == NotificationKind.ALERT;
    }

    public boolean firing() {
        return status == NotificationStatus.FIRING;
    }

    /** The same condition reported again: one alert, counted, not another row. */
    public Notification seenAgain(Instant at) {
        return new Notification(id, kind, source, severity, title, body, link, labels, fingerprint, status, recipient,
                inapp, count + 1, firstAt, at, resolvedAt);
    }

    public Notification resolved(Instant at) {
        return new Notification(id, kind, source, severity, title, body, link, labels, fingerprint,
                NotificationStatus.RESOLVED, recipient, inapp, count, firstAt, at, at);
    }

    /** A resolved alert reported again: the condition is back. */
    public Notification refiring(Instant at, String newBody) {
        return new Notification(id, kind, source, severity, title, newBody == null ? body : newBody, link, labels,
                fingerprint, NotificationStatus.FIRING, recipient, inapp, count + 1, firstAt, at, null);
    }
}
