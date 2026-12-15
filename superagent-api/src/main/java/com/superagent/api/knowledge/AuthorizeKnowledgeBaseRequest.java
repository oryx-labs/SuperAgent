package com.superagent.api.knowledge;

import java.time.Instant;

/** A person's own key for one knowledge base, and optionally when it expires. */
public record AuthorizeKnowledgeBaseRequest(String token, Instant expiresAt) {
}
