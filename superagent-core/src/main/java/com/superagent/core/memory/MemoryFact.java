package com.superagent.core.memory;

import java.time.Instant;

/**
 * One thing worth remembering: a preference, a convention, a gotcha, a task's context. {@code pinned} facts were
 * written by a person, so distilling may neither rewrite nor drop them. {@code sourceRef} says where it came from
 * ({@code chat:…}, {@code task:…}, {@code file:…}); a fact whose source the reader cannot see is not shown.
 */
public record MemoryFact(
        String id,
        MemoryScope scope,
        String scopeId,
        String category,
        String text,
        Status status,
        String sourceRef,
        double confidence,
        boolean pinned,
        String createdBy,
        String updatedBy,
        Instant createdAt,
        Instant updatedAt,
        Instant lastUsedAt,
        int useCount) {

    public enum Status { ACTIVE, SUPERSEDED, DELETED }

    public static final int MAX_TEXT = 500;
    public static final int MAX_CATEGORY = 36;

    public MemoryFact withText(String category, String text, String by, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, status, sourceRef, confidence, pinned, createdBy, by,
                createdAt, at, lastUsedAt, useCount);
    }

    public MemoryFact withPinned(boolean value, String by, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, status, sourceRef, confidence, value, createdBy, by,
                createdAt, at, lastUsedAt, useCount);
    }

    public MemoryFact withStatus(Status next, String by, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, next, sourceRef, confidence, pinned, createdBy, by,
                createdAt, at, lastUsedAt, useCount);
    }
}
