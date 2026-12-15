package com.superagent.core.knowledge;

import java.time.Instant;

/** One knowledge base of a company: the built-in store, a remote MCP server, or a code adapter. */
public record KnowledgeBase(
        String id,
        String name,
        KnowledgeBaseKind kind,
        String endpoint,
        String config,
        boolean enabled,
        KnowledgeAuthMode authMode,
        String health,
        String lastError,
        Instant lastOkAt,
        Instant createdAt,
        Instant updatedAt) {

    public static final String BUILTIN_ID = "builtin";

    public static KnowledgeBase builtin(Instant now) {
        return new KnowledgeBase(BUILTIN_ID, "内置", KnowledgeBaseKind.BUILTIN, null, null, true,
                KnowledgeAuthMode.NONE, "ok", null, now, now, now);
    }

    public KnowledgeBase withEnabled(boolean on, Instant now) {
        return new KnowledgeBase(id, name, kind, endpoint, config, on, authMode, health, lastError, lastOkAt,
                createdAt, now);
    }

    public KnowledgeBase withHealth(String status, String error, Instant now) {
        return new KnowledgeBase(id, name, kind, endpoint, config, enabled, authMode, status, error,
                "ok".equals(status) ? now : lastOkAt, createdAt, now);
    }
}
