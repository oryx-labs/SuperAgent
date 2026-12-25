package com.superagent.runtime.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The catalog lists the concrete built-in MCP tool names the MCP endpoint would offer a grant, and nothing else. */
class McpToolCatalogTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static McpToolProvider provider(Set<McpGrants.Kind> kinds, List<String> names, boolean offered) {
        return new McpToolProvider() {
            @Override public Set<McpGrants.Kind> kinds() { return kinds; }
            @Override public List<ObjectNode> tools() {
                return names.stream().map(n -> (ObjectNode) JSON.createObjectNode().put("name", n)).toList();
            }
            @Override public boolean offeredTo(McpGrants.Grant grant) { return offered; }
            @Override public McpToolResult call(McpGrants.Grant grant, String name, JsonNode args) {
                return McpToolResult.ok("");
            }
        };
    }

    private static McpGrants.Grant grant(McpGrants.Kind kind, Set<String> tools) {
        return new McpGrants.Grant("tok", kind, "ada", null, "a1", null, null, null, tools);
    }

    @Test
    void onlyTheToolsOfferedToTheGrantAreListedWithTheServerPrefix() {
        McpToolProvider chat = provider(Set.of(McpGrants.Kind.CHAT), List.of("requirement_create", "create_task"), true);
        McpToolProvider taskOnly = provider(Set.of(McpGrants.Kind.TASK), List.of("file_write"), true);
        McpToolProvider hidden = provider(Set.of(McpGrants.Kind.CHAT), List.of("secret_tool"), false);
        McpToolProvider dynamic = new McpToolProvider() {
            @Override public Set<McpGrants.Kind> kinds() { return Set.of(McpGrants.Kind.CHAT); }
            @Override public List<ObjectNode> tools() { return List.of(); }
            @Override public List<ObjectNode> tools(McpGrants.Grant grant) {
                return List.of((ObjectNode) JSON.createObjectNode().put("name", "company_tool"));
            }
            @Override public McpToolResult call(McpGrants.Grant grant, String name, JsonNode args) {
                return McpToolResult.ok("");
            }
        };
        ApplicationContext context = mock(ApplicationContext.class);
        when(context.getBeansOfType(McpToolProvider.class)).thenReturn(Map.of(
                "chat", chat, "task", taskOnly, "hidden", hidden, "dynamic", dynamic));
        McpToolCatalog catalog = new McpToolCatalog(context);

        assertThat(catalog.toolNames(grant(McpGrants.Kind.CHAT, null)))
                .containsExactly("mcp__superagent__company_tool", "mcp__superagent__create_task",
                        "mcp__superagent__requirement_create");
        assertThat(catalog.toolNames(grant(McpGrants.Kind.CHAT, Set.of("create_", "company_"))))
                .containsExactly("mcp__superagent__company_tool", "mcp__superagent__create_task");
        assertThat(catalog.toolNames(grant(McpGrants.Kind.TASK, null)))
                .containsExactly("mcp__superagent__file_write");
        assertThat(catalog.toolNames(null)).isEmpty();
    }
}
