package com.superagent.api.notify;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** One notification (or alert) as the settings page shows it, with where it has been delivered. */
public record NotificationDto(
        String id,
        String kind,
        String source,
        String severity,
        String title,
        String body,
        String link,
        Map<String, String> labels,
        String fingerprint,
        String status,
        String recipient,
        boolean inapp,
        int count,
        Instant firstAt,
        Instant lastAt,
        Instant resolvedAt,
        Instant ackAt,
        boolean acked,
        List<DeliveryDto> deliveries) {
}
