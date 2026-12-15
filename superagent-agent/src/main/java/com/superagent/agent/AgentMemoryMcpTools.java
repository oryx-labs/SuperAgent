package com.superagent.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.agent.Agent;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearch;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.knowledge.KnowledgeSearchResult;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import com.superagent.runtime.mcp.McpToolProvider;
import com.superagent.runtime.mcp.McpToolResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

import static com.superagent.runtime.mcp.McpTools.opt;
import static com.superagent.runtime.mcp.McpTools.props;
import static com.superagent.runtime.mcp.McpTools.req;
import static com.superagent.runtime.mcp.McpTools.require;
import static com.superagent.runtime.mcp.McpTools.requireOwner;
import static com.superagent.runtime.mcp.McpTools.strOrNull;
import static com.superagent.runtime.mcp.McpTools.tool;

/**
 * An agent writes its own long-term memory, one category at a time, without asking first, and searches it by content:
 * in a chat it's that chat's agent, in a task the agent that set the task off. Its owner sees and edits the result on
 * the agent's page.
 */
@Component
public class AgentMemoryMcpTools implements McpToolProvider {

    private static final String WRITE = "agent_memory_write";
    private static final String SEARCH = "memory_search";

    private final AgentService agents;
    private final TaskAgentStore taskAgents;
    private KnowledgeSearch search; // null without the knowledge module: then there is no memory_search

    public AgentMemoryMcpTools(AgentService agents, TaskAgentStore taskAgents) {
        this.agents = agents;
        this.taskAgents = taskAgents;
    }

    @Autowired(required = false)
    void setSearch(KnowledgeSearch search) {
        this.search = search;
    }

    @Override
    public Set<McpGrants.Kind> kinds() {
        return Set.of(McpGrants.Kind.CHAT, McpGrants.Kind.TASK);
    }

    /** Only a run that is some agent's: a task set off by no agent has no memory to write, so isn't offered the tool. */
    @Override
    public boolean offeredTo(McpGrants.Grant grant) {
        return agentOf(grant) != null;
    }

    private String agentOf(McpGrants.Grant grant) {
        return grant.agentId() != null ? grant.agentId()
                : grant.taskId() == null ? null : taskAgents.agentOf(grant.taskId()).orElse(null);
    }

    @Override
    public List<ObjectNode> tools() {
        ObjectNode write = tool(WRITE, "直接写你自己的长期记忆（不需要先问用户），以后每次新会话都会带上。"
                        + "记忆按类别分段，常用类别：项目理解、用户偏好、工作约定、踩过的坑，也可以用新的类别。"
                        + "mode=append 往这个类别末尾追加（默认），mode=replace 用 content 改写整个类别（content 为空则删掉这个类别）。"
                        + "每条一行、写结论；写完在回复里用一句话说明记了什么。",
                props(req("category", "string", "类别，如「项目理解」「用户偏好」「工作约定」「踩过的坑」"),
                        opt("content", "string", "要记下的内容，Markdown，每条一行"),
                        opt("mode", "string", "append（追加，默认）或 replace（改写这个类别）")), "category");
        if (search == null) {
            return List.of(write);
        }
        return List.of(write, tool(SEARCH, "按内容找你自己的长期记忆里相关的条目（每条带类别和更新时间）。"
                        + "新会话已经带上了记忆全文；记忆很长、或要确认以前记过什么时再用。只查你自己的记忆，不查文件和外部知识库"
                        + "（那些用 knowledge_search）。",
                props(req("query", "string", "要找什么"),
                        opt("limit", "integer", "最多返回几条，默认 8")), "query"));
    }

    @Override
    public McpToolResult call(McpGrants.Grant grant, String name, JsonNode args) {
        if (SEARCH.equals(name) && search != null) {
            return searchMemory(grant, args);
        }
        String user = requireOwner(grant, "写记忆");
        if (!WRITE.equals(name)) {
            throw new McpToolException("Unknown tool: " + name);
        }
        String mode = strOrNull(args, "mode");
        boolean replace = "replace".equalsIgnoreCase(mode == null ? "" : mode.strip());
        if (mode != null && !replace && !"append".equalsIgnoreCase(mode.strip())) {
            throw new McpToolException("mode 只能是 append 或 replace");
        }
        String agentId = agentOf(grant);
        if (agentId == null) {
            throw new McpToolException("这次运行不属于任何 Agent，没有记忆可写");
        }
        try {
            Agent agent = agents.requireViewer(agentId, user);
            String cat = agents.writeOwnMemory(agent, user, require(args, "category"), strOrNull(args, "content"), replace,
                    grant.sessionId(), grant.taskId());
            return McpToolResult.ok((replace ? "已改写记忆里的「" : "已记进记忆的「") + cat + "」。");
        } catch (IllegalArgumentException | NotFoundException | ForbiddenException e) {
            throw new McpToolException(e.getMessage());
        }
    }
    /** Only the agent's own memory facts in the built-in base: no external base, no authorisation, no narrowing. */
    private McpToolResult searchMemory(McpGrants.Grant grant, JsonNode args) {
        String user = requireOwner(grant, "查记忆");
        String agentId = agentOf(grant);
        if (agentId == null) {
            throw new McpToolException("这次运行不属于任何 Agent，没有记忆可查");
        }
        try {
            agents.requireViewer(agentId, user); // whoever the run is for may use the agent, so its memory
        } catch (NotFoundException | ForbiddenException e) {
            throw new McpToolException(e.getMessage());
        }
        KnowledgeSearchResult result = search.search(KnowledgeSearchQuery.ownMemory(require(args, "query"), user,
                agentId, args.path("limit").asInt(8)));
        if (result.hits().isEmpty()) {
            return McpToolResult.ok("记忆里没有相关的条目。");
        }
        StringBuilder out = new StringBuilder();
        for (KnowledgeHit h : result.hits()) {
            out.append("- [").append(h.locator() == null ? "其他" : h.locator()).append("] ").append(h.snippet());
            if (h.updatedAt() != null) {
                out.append("（").append(h.updatedAt().toString(), 0, 10).append("）");
            }
            out.append('\n');
        }
        return McpToolResult.ok(out.toString().strip());
    }
}
