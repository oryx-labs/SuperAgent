package com.superagent.api.worker;

import java.time.Instant;

/**
 * A personal Worker token as its owner sees it: never the token itself (only its hash is kept). {@code lastUsedAt}:
 * when it last connected a computer (null: not yet).
 */
public record PersonalWorkerTokenDto(String id, String name, Instant createdAt, Instant lastUsedAt) {
}
