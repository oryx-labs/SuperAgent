package com.superagent.api.task;

import java.time.Instant;

/**
 * One fact the running task learned (its category, text, origin), and whether it was promoted into the agent's own
 * memory when the task finished — what wasn't is a suggestion for someone to keep.
 */
public record TaskMemoryDto(String id, String category, String text, String sourceRef, boolean pinned, boolean promoted,
                            Instant createdAt, Instant updatedAt) {
}
