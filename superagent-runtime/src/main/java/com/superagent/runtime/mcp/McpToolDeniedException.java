package com.superagent.runtime.mcp;

/**
 * A tool call refused because the caller is not allowed to do it (not enabled, not permitted, not confirmed): the
 * record in {@code agent_action} then says {@code denied}, not {@code failed}.
 */
public class McpToolDeniedException extends McpToolException {

    public McpToolDeniedException(String message) {
        super(message);
    }
}
