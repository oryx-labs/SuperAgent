package com.superagent.api.project;

import java.time.Instant;

/**
 * One project memory entry: a short title (the fact's category) and one line of text, where it came from
 * ({@code task:…} / {@code chat:…}), and who wrote it. A {@code pinned} entry was written by a person.
 */
public record ProjectMemoryDto(String id, String title, String content, String sourceRef, String createdBy,
                               String createdByName, boolean pinned, Instant createdAt, Instant updatedAt) {
}
