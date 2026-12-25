package com.superagent.api.agent;

import java.time.Instant;
import java.util.List;

/**
 * An agent's long-term memory as its side panel shows it: the summary a fresh session is injected with (null =
 * nothing yet) and the facts behind it. {@code canEdit} only for the agent's owner; {@code distilling} while a run is
 * folding new conversation in. A {@code pinned} fact was written by a person, so distilling never rewrites it.
 */
public record AgentMemoryDto(String summary, Instant updatedAt, boolean canEdit, boolean distilling,
                             List<Fact> facts, List<Digest> digests) {

    public record Fact(String id, String category, String text, String sourceRef, double confidence, boolean pinned,
                       String createdBy, Instant createdAt, Instant updatedAt, int useCount, Instant lastUsedAt) {
    }

    /** One distilled batch of conversation (L1): its message range, segment summary and whether facts were written. */
    public record Digest(String id, Instant fromAt, Instant toAt, String fromMessageId, String toMessageId,
                         int messageCount, String digestText, String status, Instant createdAt) {
    }
}
