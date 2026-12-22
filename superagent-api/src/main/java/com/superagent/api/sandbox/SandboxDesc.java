package com.superagent.api.sandbox;

import java.time.Instant;

/**
 * One persistent sandbox for the admin page: whose it is ({@code kind}, {@code ownerId}), where it lives
 * ({@code workerId}, {@code isolation}, {@code containerRef}, {@code volumeRef}), its status and last use, and how
 * much running time and cost it has on record.
 */
public record SandboxDesc(String id, String kind, String ownerId, String workerId, String isolation, String status,
                          String containerRef, String volumeRef, Instant lastUsedAt, Instant lastStartedAt,
                          Instant stoppedAt, Instant createdAt, long runningSeconds, double costUsd) {
}
