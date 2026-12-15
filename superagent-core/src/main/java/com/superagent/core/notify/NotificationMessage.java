package com.superagent.core.notify;

import java.util.Map;

/**
 * What a module publishes. It becomes a {@link Notification} and, through routes, deliveries. A module that cannot
 * depend on the notify module injects {@link NotificationPublisher} and hands it one of these.
 *
 * <p>{@code inapp}: also put it on the recipient's to-do page. Leave it false when the module already raises its
 * own to-do item (a quota alert, for instance), so the user is not told twice.
 */
public record NotificationMessage(
        NotificationKind kind,
        String source,
        NotificationSeverity severity,
        String title,
        String body,
        String link,
        Map<String, String> labels,
        String fingerprint,
        String recipient,
        boolean inapp) {

    public NotificationMessage {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        severity = severity == null ? NotificationSeverity.INFO : severity;
        kind = kind == null ? NotificationKind.ALERT : kind;
        source = source == null ? "system" : source;
    }

    /** A condition, reported every time it is observed: same fingerprint means the same alert. */
    public static NotificationMessage alert(String source, NotificationSeverity severity, String title, String body,
                                            String fingerprint) {
        return new NotificationMessage(NotificationKind.ALERT, source, severity, title, body, null, Map.of(),
                fingerprint, null, true);
    }

    public static NotificationMessage alertFor(String recipient, String source, NotificationSeverity severity,
                                               String title, String body, String fingerprint) {
        return new NotificationMessage(NotificationKind.ALERT, source, severity, title, body, null, Map.of(),
                fingerprint, recipient, false);
    }

    /** One-way information, no state to resolve. */
    public static NotificationMessage notice(String source, NotificationSeverity severity, String title, String body,
                                             String fingerprint) {
        return new NotificationMessage(NotificationKind.NOTICE, source, severity, title, body, null, Map.of(),
                fingerprint, null, true);
    }

    public NotificationMessage withLink(String url) {
        return new NotificationMessage(kind, source, severity, title, body, url, labels, fingerprint, recipient, inapp);
    }

    public NotificationMessage withLabel(String key, String value) {
        Map<String, String> next = new java.util.LinkedHashMap<>(labels);
        next.put(key, value);
        return new NotificationMessage(kind, source, severity, title, body, link, next, fingerprint, recipient, inapp);
    }

    public NotificationMessage withInapp(boolean on) {
        return new NotificationMessage(kind, source, severity, title, body, link, labels, fingerprint, recipient, on);
    }

    public NotificationMessage withRecipient(String person) {
        return new NotificationMessage(kind, source, severity, title, body, link, labels, fingerprint, person, inapp);
    }
}
