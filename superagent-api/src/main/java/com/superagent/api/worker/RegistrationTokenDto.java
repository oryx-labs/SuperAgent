package com.superagent.api.worker;

import java.time.Instant;

/**
 * A registration token as the platform's admins see it: never the token itself (only its hash is kept).
 * {@code disabled}: it can't register Workers; {@code lastUsedAt}: when it last did (null: not yet).
 */
public record RegistrationTokenDto(String id, String name, boolean disabled, String createdBy, Instant createdAt,
                                   Instant lastUsedAt) {
}
