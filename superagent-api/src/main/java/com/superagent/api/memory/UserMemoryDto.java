package com.superagent.api.memory;

import java.time.Instant;
import java.util.List;

/**
 * The signed-in user's personal memory as the account settings page shows it: the summary and the facts behind it.
 * Only the user themselves (or their SuperAgent) writes here; every other agent may only read.
 */
public record UserMemoryDto(String summary, Instant updatedAt, List<Fact> facts) {

    public record Fact(String id, String category, String text, String createdBy, Instant createdAt, Instant updatedAt,
                       int useCount) {
    }
}
