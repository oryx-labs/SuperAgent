package com.superagent.api.knowledge;

/**
 * Adding an external knowledge base: an MCP server, or one of our code adapters ({@code adapter} names which). The
 * built-in one always exists.
 */
public record CreateKnowledgeBaseRequest(
        String name,
        String kind,
        String endpoint,
        String config,
        String authMode,
        KnowledgeOAuthSettings oauth,
        String adapter) {

    public CreateKnowledgeBaseRequest(String name, String kind, String endpoint, String config, String authMode) {
        this(name, kind, endpoint, config, authMode, null, null);
    }

    public CreateKnowledgeBaseRequest(String name, String kind, String endpoint, String config, String authMode,
                                      KnowledgeOAuthSettings oauth) {
        this(name, kind, endpoint, config, authMode, oauth, null);
    }
}
