package com.superagent.core.notify;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Which notifications go to which channel instances. An empty field matches anything; every entry of
 * {@code labels} must be present on the notification. With no matching route, a notification goes to every
 * enabled instance that accepts its severity, so the system works before anyone configures a route.
 * {@code repeatMinutes} is how long a still-firing alert may go without telling the same channel again.
 * {@code groupMinutes}: gather everything for one channel into a single digest at the end of each window
 * (0 = send each one as it happens).
 * {@code recipients}: who a person-addressed channel (in-app, SMS, mail) tells, when this route takes the
 * notification outside the default. Entries are {@code ADMIN}, {@code OWNER} (the notification's own recipient),
 * {@code USER:<id>} or {@code DEPT:<departmentId>} (that department's manager). Empty keeps the default: the
 * recipient, or the company's administrators.
 */
public record NotificationRoute(
        String id,
        String name,
        NotificationKind kind,
        String source,
        NotificationSeverity minSeverity,
        Map<String, String> labels,
        boolean enabled,
        List<String> channelIds,
        int repeatMinutes,
        int groupMinutes,
        List<String> recipients,
        Instant createdAt) {

    public NotificationRoute(String id, String name, NotificationKind kind, String source,
                             NotificationSeverity minSeverity, Map<String, String> labels, boolean enabled,
                             List<String> channelIds, int repeatMinutes, int groupMinutes, Instant createdAt) {
        this(id, name, kind, source, minSeverity, labels, enabled, channelIds, repeatMinutes, groupMinutes,
                List.of(), createdAt);
    }

    public NotificationRoute(String id, String name, NotificationKind kind, String source,
                             NotificationSeverity minSeverity, Map<String, String> labels, boolean enabled,
                             List<String> channelIds, int repeatMinutes, Instant createdAt) {
        this(id, name, kind, source, minSeverity, labels, enabled, channelIds, repeatMinutes, 0, List.of(), createdAt);
    }

    public NotificationRoute {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        channelIds = channelIds == null ? List.of() : List.copyOf(channelIds);
        recipients = recipients == null ? List.of() : List.copyOf(recipients);
        minSeverity = minSeverity == null ? NotificationSeverity.INFO : minSeverity;
        groupMinutes = Math.max(0, groupMinutes);
    }

    public boolean matches(Notification n) {
        if (!enabled || !n.severity().atLeast(minSeverity)) {
            return false;
        }
        if (kind != null && kind != n.kind()) {
            return false;
        }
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
