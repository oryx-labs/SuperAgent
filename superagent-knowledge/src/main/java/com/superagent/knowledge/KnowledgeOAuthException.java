package com.superagent.knowledge;

/**
 * A knowledge-base sign-in that can't go on; {@link #code()} is what the page is told (the browser is on a full-page
 * redirect, so it gets a flag, not an error body).
 */
public class KnowledgeOAuthException extends RuntimeException {

    private final String code;

    public KnowledgeOAuthException(String code) {
        super(code);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
