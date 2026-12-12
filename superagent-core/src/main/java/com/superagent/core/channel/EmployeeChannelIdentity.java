package com.superagent.core.channel;

import java.time.Instant;

/** An employee's own authorization on one channel, kept encrypted; used when sending as that person. */
public record EmployeeChannelIdentity(
        String owner,
        String channel,
        String externalId,
        String tokenCipher,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt) {
}
