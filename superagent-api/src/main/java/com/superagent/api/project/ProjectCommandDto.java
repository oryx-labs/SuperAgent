package com.superagent.api.project;

import java.time.Instant;
import java.util.List;

/**
 * One instruction in a project's command queue: where it came from, who sent it, what it says, whether handled, and
 * the tasks the queue round created for it ({@code taskIds}).
 */
public record ProjectCommandDto(String id, String projectId, String source, String sender, String content,
                                String status, Instant createdAt, Instant handledAt, List<String> taskIds) {
}
