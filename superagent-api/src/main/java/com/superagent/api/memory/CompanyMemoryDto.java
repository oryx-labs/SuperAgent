package com.superagent.api.memory;

import java.time.Instant;
import java.util.List;

/**
 * The company's shared memory as the settings page shows it: the summary every new agent session carries (null =
 * nothing written yet) and the facts behind it. Only administrators change them; every member may read.
 */
public record CompanyMemoryDto(String summary, Instant updatedAt, List<Fact> facts) {

    public record Fact(String id, String category, String text, String createdBy, Instant createdAt, Instant updatedAt,
                       int useCount) {
    }
}
