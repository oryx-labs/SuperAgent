package com.superagent.core.notify;

import java.time.Instant;

/**
 * One configured destination: a group robot, an HTTP endpoint, the SMS account, or the to-do page itself.
 * {@code target} is what the type means by it (a group robot's URL, an endpoint's URL, a phone number placeholder);
 * {@code configCipher} holds the type's JSON configuration encrypted with the secret cipher. Each failure is
 * counted: three in a row make the instance unhealthy and raise an alert for administrators, and the next success
 * clears it.
 */
public record ChannelInstance(
        String id,
        ChannelType type,
        String name,
        String target,
        boolean enabled,
        String configCipher,
        NotificationSeverity minSeverity,
        int consecutiveFailures,
        Instant lastSuccessAt,
        String lastError,
        Instant createdAt) {

    public ChannelInstance {
        minSeverity = minSeverity == null ? NotificationSeverity.INFO : minSeverity;
    }

    public boolean sends(NotificationSeverity severity) {
        return enabled && severity.atLeast(minSeverity);
    }

    public ChannelInstance withFailure(String error, int threshold) {
        int failures = consecutiveFailures + 1;
        String message = error == null ? "" : error.length() > 900 ? error.substring(0, 900) : error;
        return new ChannelInstance(id, type, name, target, enabled, configCipher, minSeverity, failures, lastSuccessAt,
                message, createdAt);
    }

    public ChannelInstance withSuccess(Instant at) {
        return new ChannelInstance(id, type, name, target, enabled, configCipher, minSeverity, 0, at, null, createdAt);
    }

    public boolean unhealthy() {
        return consecutiveFailures >= 3;
    }
}
