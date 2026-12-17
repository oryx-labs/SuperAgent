package com.superagent.core.memory;

import java.time.Instant;

/** The audit of what a model or a person did to one scope's memory. */
public record MemoryEvent(
        String id,
        MemoryScope scope,
        String scopeId,
        String factId,
        Action action,
        String beforeText,
        String afterText,
        String actor,
        String reason,
        Instant createdAt) {

    public enum Action { ADD, UPDATE, DELETE, SUPERSEDE, PROMOTE, FORGET, DISTILL }
}
