package com.superagent.core.knowledge;

import java.time.Instant;

/** One indexed piece of a source in the built-in knowledge base. External bases have no chunks: they are queried live. */
public record KnowledgeChunk(
        String id,
        String baseId,
        String sourceType,
        String sourceId,
        int seq,
        String title,
        String locator,
        String text,
        String owner,
        String agentId,
        String projectId,
        Instant sourceUpdatedAt) {
}
