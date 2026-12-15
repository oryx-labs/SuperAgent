package com.superagent.api.knowledge;

/** A code adapter an administrator can add a knowledge base with. {@code access}: "connector" or "base". */
public record KnowledgeAdapterDto(String type, String label, String access, boolean needsEndpoint) {
}
