package com.superagent.api.knowledge;

import java.time.Instant;

/** One person's authorisation state for one external knowledge base. */
public record KnowledgeAuthDto(String baseId, String status, Instant authorizedAt, Instant expiresAt) {
}
