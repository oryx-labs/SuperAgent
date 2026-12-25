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
        int useCount,
        /** Whether every member who can reach the agent sees it, or only {@link #visibleTo} (docs §5.7). */
        Visibility visibility,
        /**
         * For a {@link Visibility#PRIVATE} fact: the member whose private context it belongs to (content read with
         * their own credential; never in the shared summary or distillation). Null for shared facts.
         */
        String visibleTo,
        /** When it was marked deleted, null while the row is live: memory is a company asset, so the row stays. */
        Instant deletedAt,
        String deletedBy,
        String deleteReason) {

    public enum Status { ACTIVE, SUPERSEDED, DELETED }

    public enum Visibility { SHARED, PRIVATE }

    public static final int MAX_TEXT = 500;
    public static final int MAX_CATEGORY = 36;

    public MemoryFact(String id, MemoryScope scope, String scopeId, String category, String text, Status status,
                      String sourceRef, double confidence, boolean pinned, String createdBy, String updatedBy,
                      Instant createdAt, Instant updatedAt, Instant lastUsedAt, int useCount) {
        this(id, scope, scopeId, category, text, status, sourceRef, confidence, pinned, createdBy, updatedBy,
                createdAt, updatedAt, lastUsedAt, useCount, Visibility.SHARED, null);
    }

    public MemoryFact(String id, MemoryScope scope, String scopeId, String category, String text, Status status,
                      String sourceRef, double confidence, boolean pinned, String createdBy, String updatedBy,
                      Instant createdAt, Instant updatedAt, Instant lastUsedAt, int useCount,
                      Visibility visibility, String visibleTo) {
        this(id, scope, scopeId, category, text, status, sourceRef, confidence, pinned, createdBy, updatedBy,
                createdAt, updatedAt, lastUsedAt, useCount, visibility, visibleTo, null, null, null);
    }

    public MemoryFact {
        visibility = visibility == null ? Visibility.SHARED : visibility;
        if (visibility == Visibility.SHARED) {
            visibleTo = null;
        }
    }

    /** A shared fact everyone who can reach the agent sees; the only kind the shared summary may hold. */
    public boolean shared() {
        return visibility == Visibility.SHARED;
    }

    /** Whether {@code reader} may see it: shared facts (source checked separately) and their own private ones. */
    public boolean visibleTo(String reader) {
        return shared() || (reader != null && reader.equals(visibleTo));
    }

    /** True once the fact carries a delete mark; default reads leave it out, trace reads still find it. */
    public boolean deleted() {
        return deletedAt != null;
    }

    public MemoryFact withText(String category, String text, String by, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, status, sourceRef, confidence, pinned, createdBy, by,
                createdAt, at, lastUsedAt, useCount, visibility, visibleTo, deletedAt, deletedBy, deleteReason);
    }

    public MemoryFact withPinned(boolean value, String by, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, status, sourceRef, confidence, value, createdBy, by,
                createdAt, at, lastUsedAt, useCount, visibility, visibleTo, deletedAt, deletedBy, deleteReason);
    }

    public MemoryFact withStatus(Status next, String by, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, next, sourceRef, confidence, pinned, createdBy, by,
                createdAt, at, lastUsedAt, useCount, visibility, visibleTo, deletedAt, deletedBy, deleteReason);
    }

    /** Marks the row deleted without touching its status: a superseded fact stays superseded. */
    public MemoryFact withDeleted(String by, String reason, Instant at) {
        return new MemoryFact(id, scope, scopeId, category, text, status, sourceRef, confidence, pinned, createdBy,
                updatedBy, createdAt, updatedAt, lastUsedAt, useCount, visibility, visibleTo, at, by, reason);
    }
}
