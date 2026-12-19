package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearch;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.knowledge.KnowledgeSearchResult;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import com.superagent.runtime.mcp.McpToolProvider;
import com.superagent.runtime.mcp.McpToolResult;
import com.superagent.runtime.mcp.McpTools;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code knowledge_search}: the one retrieval tool every run gets, over every enabled knowledge base. */
@Component
public class KnowledgeMcpTools implements McpToolProvider {

    private static final String SEARCH = "knowledge_search";

    private final KnowledgeSearch search;
    private final TaskAgentStore taskAgents;
    private KnowledgeSearchSettings settings; // optional: caps searches per turn; defaults when absent
    /** Searches made in a turn, keyed by its MCP grant token; tokens are per turn, so the map is bounded by use. */
    private final Map<String, Integer> perTurn = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                    return size() > 1024;
                }
            });

    public KnowledgeMcpTools(KnowledgeSearch search, TaskAgentStore taskAgents) {
        this.search = search;
        this.taskAgents = taskAgents;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSearchSettings(KnowledgeSearchSettings settings) {
        this.settings = settings;
    }

    /** The agent the run is for: a chat's own, or the one that set the task off (so its narrowing applies there too). */
    private String agentOf(McpGrants.Grant grant) {
        return grant.agentId() != null ? grant.agentId()
                : grant.taskId() == null ? null : taskAgents.agentOf(grant.taskId()).orElse(null);
    }

    @Override
    public Set<McpGrants.Kind> kinds() {
        return EnumSet.allOf(McpGrants.Kind.class);
    }

    @Override
    public List<ObjectNode> tools() {
        return List.of(McpTools.tool(SEARCH,
                "Search the company's knowledge bases: built-in files and memories, plus connected MCP / adapter bases. "
                        + "Returns snippets with their source. A built-in file hit carries its file id (sourceId, also "
                        + "in ref as file:<id>#<chunk>): read the whole file with file_read or pull it into the "
                        + "workspace with file_pull. Use it when the user mentions earlier work or materials, or "
                        + "before starting a task.",
                McpTools.props(
                        McpTools.req("query", "string", "What to look for"),
                        McpTools.opt("bases", "string", "Comma-separated knowledge base ids; empty for every enabled base"),
                        McpTools.opt("types", "string", "Comma-separated source types, e.g. file,document,memory_fact"),
                        McpTools.opt("limit", "integer", "Maximum hits, default 8")),
                "query"));
    }

    @Override
    public McpToolResult call(McpGrants.Grant grant, String name, JsonNode args) {
        if (!SEARCH.equals(name)) {
            throw new McpToolException("未知工具：" + name);
        }
        String owner = McpTools.requireOwner(grant, "知识检索");
        int maxPerRound = (settings == null ? KnowledgeSearchSettings.DEFAULTS : settings.current()).maxPerRound();
        int used;
        synchronized (perTurn) {
            used = perTurn.getOrDefault(grant.token(), 0) + 1;
            perTurn.put(grant.token(), used);
        }
        if (used > maxPerRound) {
            throw new McpToolException("本轮知识检索已达上限（" + maxPerRound + " 次）。请根据已有结果作答，整理好问题后再试。");
        }
        String query = McpTools.require(args, "query");
        KnowledgeSearchResult result = search.search(new KnowledgeSearchQuery(query,
                csv(McpTools.str(args, "bases")), csv(McpTools.str(args, "types")), owner, agentOf(grant), null,
                args.path("limit").asInt(8)));
        return McpToolResult.ok(text(result));
    }

    private static String text(KnowledgeSearchResult r) {
        StringBuilder sb = new StringBuilder();
        if (r.hits().isEmpty()) {
            sb.append("没有找到相关资料。");
        } else {
            boolean file = false;
            for (KnowledgeHit h : r.hits()) {
                sb.append("- [").append(h.baseName()).append(" · ").append(h.type()).append("] ")
                        .append(h.title() == null ? "(无标题)" : h.title());
                if (h.locator() != null && !h.locator().isBlank()) {
                    sb.append("（").append(h.locator()).append("）");
                }
                sb.append(" · ").append(h.ref()).append('\n').append("  ").append(h.snippet()).append('\n');
                for (KnowledgeHit.Segment m : h.more()) {
                    sb.append("  · ");
                    if (m.locator() != null && !m.locator().isBlank()) {
                        sb.append(m.locator()).append("：");
                    }
                    sb.append(m.snippet()).append('\n');
                }
                if ("file".equals(h.type()) && h.sourceId() != null && !h.sourceId().isBlank()) {
                    file = true;
                }
            }
            if (file) {
                sb.append("\n（内置文件命中的文件 id 在 ref 里 file: 之后；可用 file_read 读全文，或用 file_pull 取到工作区。）");
            }
        }
        if (!r.unavailable().isEmpty()) {
            sb.append("\n不可用的知识库：");
            for (KnowledgeSearchResult.Unavailable u : r.unavailable()) {
                sb.append(u.base()).append(" (").append(u.reason()).append(") ");
            }
        }
        return sb.toString().strip();
    }

    private static List<String> csv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
