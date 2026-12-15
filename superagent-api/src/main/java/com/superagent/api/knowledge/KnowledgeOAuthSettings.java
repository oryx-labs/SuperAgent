package com.superagent.api.knowledge;

/**
 * The OAuth app a knowledge base signs people in with (authorization code + PKCE). In a request a blank
 * {@code clientSecret} keeps the saved one; in a response it is never present: {@code secretSet} says whether one is.
 */
public record KnowledgeOAuthSettings(
        String authorizeUrl,
        String tokenUrl,
        String clientId,
        String clientSecret,
        String scopes,
        boolean secretSet) {
}
