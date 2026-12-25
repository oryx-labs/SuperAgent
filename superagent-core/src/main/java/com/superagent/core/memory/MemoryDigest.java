package com.superagent.core.memory;

import java.time.Instant;

/**
 * L1 of the memory pipeline: one batch of conversation messages, already condensed, from which facts are drawn.
 * A digest is kept after it has produced facts, so the run log can show what was distilled and when. {@code status}
 * is {@link Status#PENDING_MERGE} while its facts have not been written yet (the model failed, or memory was full and
 * the fact waits for a merge), and {@link Status#PRODUCED} once they have.
 */
public record MemoryDigest(
        String id,
        MemoryScope scope,
        String scopeId,
        Instant fromAt,
        Instant toAt,
        String fromMessageId,
        String toMessageId,
        int messageCount,
        String digestText,
        Status status,
        Instant createdAt) {

    public enum Status { PRODUCED, PENDING_MERGE }

    public MemoryDigest withStatus(Status next) {
        return new MemoryDigest(id, scope, scopeId, fromAt, toAt, fromMessageId, toMessageId, messageCount, digestText,
                next, createdAt);
    }

    public MemoryDigest withDigestText(String text) {
        return new MemoryDigest(id, scope, scopeId, fromAt, toAt, fromMessageId, toMessageId, messageCount, text,
                status, createdAt);
    }
}
