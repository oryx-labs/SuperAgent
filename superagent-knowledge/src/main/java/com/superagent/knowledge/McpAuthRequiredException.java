package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeAuthRequiredException;

/** The MCP server refused the call: this person (or the app) must authorise it before the base can be searched. */
public class McpAuthRequiredException extends KnowledgeAuthRequiredException {

    public McpAuthRequiredException(String message) {
        super(message);
    }
}
