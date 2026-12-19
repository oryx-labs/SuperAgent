package com.superagent.core.knowledge;

import java.time.Instant;

/**
 * Where one source stands in the built-in index: {@code INDEXED} from its text, {@code NAME_ONLY} when nothing could be
 * read from it (only its title went in), or {@code FAILED} with the reason — old chunks, if any, stay until a retry
 * succeeds. A removed source has no state.
 */
public record KnowledgeSourceState(String sourceType, String sourceId, Status status, String error, int chunks,
                                   Instant updatedAt) {

    public enum Status { INDEXED, NAME_ONLY, FAILED }

    public KnowledgeSourceState {
        status = status == null ? Status.INDEXED : status;
        error = error == null || error.isBlank() ? null
                : error.length() <= 1000 ? error : error.substring(0, 1000);
        chunks = Math.max(0, chunks);
    }
}
