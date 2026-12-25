package com.superagent.runtime.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Set;

/**
 * Tools a module offers to agents through SuperAgent's own MCP server. Each module registers its own
 * provider (a Spring bean), so the MCP endpoint only speaks the protocol and never depends on the
 * modules behind it. {@link #kinds()} says which runs see the tools: a chat, a task, a SuperAgent round.
 */
public interface McpToolProvider {

    Set<McpGrants.Kind> kinds();

    /** Tool definitions (name, description, inputSchema), built with {@link McpTools}. */
    List<ObjectNode> tools();

    /**
     * The tool definitions one run is offered: by default every tool this provider lists; a provider whose tools
     * depend on who is running (a company's own tools, filtered by the initiator's permissions) filters here.
     */
    default List<ObjectNode> tools(McpGrants.Grant grant) {
        return tools();
    }

    /**
     * Runs one of this provider's tools for the run the grant stands for. Tool-level failures (bad
     * arguments, not found, not allowed) throw {@link McpToolException}; the agent sees them and can retry.
     */
    McpToolResult call(McpGrants.Grant grant, String name, JsonNode args);

    default boolean handles(String name) {
        return tools().stream().anyMatch(t -> name.equals(t.path("name").asText()));
    }

    /**
     * The outside system these tools act on (feishu_doc, dingtalk_doc, link…), or null when they only touch
     * SuperAgent's own data. A provider with a system has its calls recorded in {@code agent_action}.
     */
    default String system() {
        return null;
    }

    /** Whether a tool reads or writes the outside system: {@code read} or {@code write} (default write). */
    default String access(String tool) {
        return com.superagent.core.security.AgentAction.WRITE;
    }

    /** A readable description of what the tool acts on (document title/id, URL…), never its content; may be null. */
    default String target(String tool, JsonNode args) {
        return null;
    }

    /** Which credential the call uses: personal (the employee's own authorization), shared, or null. */
    default String credential() {
        return null;
    }

    /**
     * Whether this run is offered the tools at all, beyond {@link #kinds()}: every tool listed rides along with each
     * of the run's model requests, so tools that could only refuse here (a company with no Feishu set up, a chat
     * outside any project) are better left out. Asked in the run's company.
     */
    default boolean offeredTo(McpGrants.Grant grant) {
        return true;
    }
}
