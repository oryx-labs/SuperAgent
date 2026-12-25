package com.superagent.runtime.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The concrete CLI tool names ({@code mcp__superagent__<name>}) of the built-in MCP server a run may use, computed
 * from the registered providers by the same filter the MCP endpoint applies: the run's kind, each provider's
 * {@code offeredTo}, its per-grant tool definitions, and the grant's own tool set. Callers put these names in the
 * CLI's allowed-tools list, so a new provider or a connected company MCP tool shows up without another hardcoded
 * allowlist; the endpoint still offers only these tools and re-checks every call's permission.
 */
@Component
public class McpToolCatalog {

    private static final Logger log = LoggerFactory.getLogger(McpToolCatalog.class);

    private final ApplicationContext context;

    public McpToolCatalog(ApplicationContext context) {
        this.context = context;
    }

    public List<String> toolNames(McpGrants.Grant grant) {
        if (grant == null) {
            return List.of();
        }
        Set<String> out = new TreeSet<>();
        Collection<McpToolProvider> providers = context.getBeansOfType(McpToolProvider.class).values();
        for (McpToolProvider p : providers) {
            try {
                if (!p.kinds().contains(grant.kind()) || !p.offeredTo(grant)) {
                    continue;
                }
                for (ObjectNode t : p.tools(grant)) {
                    String name = t.path("name").asText("");
                    if (!name.isBlank() && grant.offers(name)) {
                        out.add(McpGrants.BUILTIN_SERVER + "__" + name);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("reading the tools of provider {} failed: {}", p.getClass().getSimpleName(), e.getMessage());
            }
        }
        return new ArrayList<>(out);
    }
}
