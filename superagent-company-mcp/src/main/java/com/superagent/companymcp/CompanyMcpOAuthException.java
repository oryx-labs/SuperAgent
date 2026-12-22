package com.superagent.companymcp;

/**
 * A company MCP sign-in that can't go on; {@link #code()} is what the page is told (the browser is on a full-page
 * redirect, so it gets a flag, not an error body).
 */
public class CompanyMcpOAuthException extends RuntimeException {

    private final String code;

    public CompanyMcpOAuthException(String code) {
        super(code);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
