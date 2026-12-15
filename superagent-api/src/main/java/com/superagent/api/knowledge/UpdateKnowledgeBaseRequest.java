package com.superagent.api.knowledge;

/** Changing a knowledge base: name, connection, enable / disable. Null fields stay as they are. */
public record UpdateKnowledgeBaseRequest(
        String name,
        String endpoint,
        String config,
        Boolean enabled,
        String authMode,
        KnowledgeOAuthSettings oauth) {

    public UpdateKnowledgeBaseRequest(String name, String endpoint, String config, Boolean enabled, String authMode) {
        this(name, endpoint, config, enabled, authMode, null);
    }
}
