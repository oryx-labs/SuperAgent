package com.superagent.core.sandbox;

import java.time.Instant;
import java.time.LocalDate;

/**
 * What a sandbox used on one day: running seconds (compute) and the disk its volumes hold. The model cost (tokens)
 * is kept separately by usage records, attributed to the person or the project the same way.
 */
public record SandboxUsage(String sandboxId, LocalDate day, long runningSeconds, long diskMb, Instant updatedAt) {
}
