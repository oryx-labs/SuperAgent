package com.superagent.core.memory;

import java.time.Instant;

/** What a fresh session is injected with: the active facts of one scope, rendered by category. Always generated. */
public record MemorySummary(MemoryScope scope, String scopeId, String text, Instant updatedAt) {
}
