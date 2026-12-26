package com.superagent.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.agent.Agent;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import com.superagent.runtime.mcp.McpToolProvider;
import com.superagent.runtime.mcp.McpToolResult;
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
 * An agent's memory tools: it writes facts without asking first, forgets one it knows is no longer true, and searches
 * them by content. In a chat it's that chat's agent, in a task the agent that set the task off. Its owner sees and
 * edits the same facts on the agent's page.
 */
@Component
public class AgentMemoryMcpTools implements McpToolProvider {

    private static final String WRITE = "memory_write";
    private static final String FORGET = "memory_forget";
    private static final String SEARCH = "memory_search";

    private final AgentService agents;
    private final TaskAgentStore taskAgents;

    public AgentMemoryMcpTools(AgentService agents, TaskAgentStore taskAgents) {
        this.agents = agents;
        this.taskAgents = taskAgents;
    }

    @Override
    public Set<McpGrants.Kind> kinds() {
        return Set.of(McpGrants.Kind.CHAT, McpGrants.Kind.TASK, McpGrants.Kind.SUPER);
    }

    /** Only a run that is some agent's: a task set off by no agent has no memory to write, so isn't offered the tools. */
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
        ObjectNode write = tool(WRITE, "直接写记忆（不需要先问用户）。scope=agent（默认）：你自己的长期记忆，以后的会话都会带上；"
                        + "scope=task：这次任务的工作记忆，任务里的人和 Agent 都能看，任务结束时仍有长期价值的会晋升到 Agent 记忆。"
                        + "scope=user：人的记忆，仅 SuperAgent 可写，记用户相关的事实。"
                        + "一条事实一行、写结论；常用类别：项目理解、用户偏好、工作约定、踩过的坑、进行中与待办、关键事实，"
                        + "也可以用新的类别。记完在回复里用一句话说明记了什么。",
                props(req("category", "string", "类别，如「项目理解」「用户偏好」「工作约定」「踩过的坑」"),
                        req("text", "string", "要记下的一条事实，一句话"),
                        opt("scope", "string", "agent（默认，自己的长期记忆）、task（这次任务的工作记忆）或 user（人的记忆，仅 SuperAgent 可写）"),
                        opt("scope_id", "string", "作用域 id：task 时可省略，默认就是这次任务"),
                        opt("visibility", "string", "shared（默认，大家可见）或 private（只有发起这次执行的成员看得到，"
                                + "不进共享摘要；用成员自己的凭据读到的内容要标 private）")), "category", "text");
        ObjectNode forget = tool(FORGET, "删掉你自己长期记忆里一条已经不再成立的事实（先用 memory_search 找到它的 id）。"
                        + "人的记忆和其他 Agent 的记忆不能删。",
                props(req("fact_id", "string", "要删掉的事实 id")), "fact_id");
        ObjectNode search = tool(SEARCH, "按内容找记忆里相关的事实（每条带类别、来源和更新时间）。普通 Agent 查自己的长期记忆、公司记忆和"
                        + "人的记忆（只读，标明「人的记忆」）；SuperAgent 只读查自己、人的记忆和用户可见的各个 Agent 的长期记忆，"
                        + "每条标明来自哪个 Agent。人的记忆对其他 Agent 只读，不能写也不能删。"
                        + "新会话已经带上了摘要；记忆较长、或要确认以前记过什么时再用。不查文件和外部知识库（那些用 knowledge_search）。",
                props(req("query", "string", "要找什么"),
                        opt("limit", "integer", "最多返回几条，默认 8")), "query");
        return List.of(write, forget, search);
    }

    @Override
    public McpToolResult call(McpGrants.Grant grant, String name, JsonNode args) {
        return switch (name) {
            case WRITE -> write(grant, args);
            case FORGET -> forget(grant, args);
            case SEARCH -> search(grant, args);
            default -> throw new McpToolException("Unknown tool: " + name);
        };
    }

    private McpToolResult write(McpGrants.Grant grant, JsonNode args) {
        String user = requireOwner(grant, "写记忆");
        Agent agent = agent(grant, user, "写记忆");
        String scope = strOrNull(args, "scope");
        String scopeId = strOrNull(args, "scope_id");
        String source = grant.sessionId() != null ? "chat:" + grant.sessionId()
                : grant.taskId() != null ? "task:" + grant.taskId() : null;
        try {
            if (scope != null && "task".equalsIgnoreCase(scope.strip())) {
                String taskId = scopeId == null || scopeId.isBlank() ? grant.taskId() : scopeId.strip();
                if (taskId == null || !taskId.equals(grant.taskId())) {
                    throw new McpToolException("只能写这次任务的工作记忆");
                }
                var fact = agents.writeTaskMemory(agent, user, taskId, require(args, "category"),
                        require(args, "text"), source);
                return McpToolResult.ok("已记进任务记忆「" + fact.category() + "」（id " + fact.id() + "）。");
            }
            if (scope != null && "user".equalsIgnoreCase(scope.strip())) {
                if (!agent.isSuper()) {
                    throw new McpToolException("只有 SuperAgent 才能写人的记忆（scope=user）；普通 Agent 请用 scope=agent");
                }
                var fact = agents.writeUserMemory(agent, user, require(args, "category"), require(args, "text"), source);
                return McpToolResult.ok("已记进人的记忆「" + fact.category() + "」（id " + fact.id() + "）。");
            }
            if (scope != null && !scope.isBlank() && !"agent".equalsIgnoreCase(scope.strip())) {
                throw new McpToolException("scope 只能是 agent、task 或 user");
            }
            if (scopeId != null && !scopeId.isBlank() && !scopeId.strip().equals(agent.id())) {
                throw new McpToolException("只能写你自己这个 Agent 的记忆");
            }
            String visibility = strOrNull(args, "visibility");
            boolean isPrivate = visibility != null && "private".equalsIgnoreCase(visibility.strip());
            if (visibility != null && !visibility.isBlank() && !isPrivate
                    && !"shared".equalsIgnoreCase(visibility.strip())) {
                throw new McpToolException("visibility 只能是 shared 或 private");
            }
            var fact = isPrivate
                    ? agents.writePrivateMemory(agent, user, require(args, "category"), require(args, "text"), source)
                    : agents.writeOwnMemory(agent, user, require(args, "category"), require(args, "text"), source);
            return McpToolResult.ok("已记进" + (isPrivate ? "你的私有记忆" : "记忆") + "「" + fact.category()
                    + "」（id " + fact.id() + "）。");
        } catch (IllegalArgumentException | IllegalStateException | NotFoundException | ForbiddenException e) {
            throw new McpToolException(e.getMessage());
        }
    }

    private McpToolResult forget(McpGrants.Grant grant, JsonNode args) {
        String user = requireOwner(grant, "删记忆");
        Agent agent = agent(grant, user, "删记忆");
        try {
            agents.deleteFact(agent.id(), user, require(args, "fact_id"));
            return McpToolResult.ok("已删掉这条记忆。");
        } catch (IllegalArgumentException | NotFoundException | ForbiddenException e) {
            throw new McpToolException(e.getMessage());
        }
    }

    /** Only the agent's own memory facts (the SuperAgent's: every agent the user can see, read-only), no external base. */
    private McpToolResult search(McpGrants.Grant grant, JsonNode args) {
        String user = requireOwner(grant, "查记忆");
        Agent agent = agent(grant, user, "查记忆");
        String query = require(args, "query");
        int limit = args.path("limit").asInt(8);
        boolean crossAgent = agent.isSuper();
        List<KnowledgeHit> hits = crossAgent ? agents.searchMemoryAcrossAgents(agent, user, query, limit)
                : agents.searchMemory(agent, user, query, limit);
        if (hits.isEmpty()) {
            return McpToolResult.ok("记忆里没有相关的条目。");
        }
        StringBuilder out = new StringBuilder();
        String ownTitle = agent.name() + " 的记忆";
        for (KnowledgeHit h : hits) {
            out.append("- ");
            if (crossAgent || (h.title() != null && !h.title().equals(ownTitle))) {
                out.append(h.title() == null ? "其他" : h.title()).append(" ");
            }
            out.append("[").append(h.locator() == null ? "其他" : h.locator()).append("] ").append(h.snippet());
            if (h.updatedAt() != null) {
                out.append("（").append(h.updatedAt().toString(), 0, 10).append("）");
            }
            out.append('\n');
        }
        return McpToolResult.ok(out.toString().strip());
    }

    /** The agent this run is, as seen by {@code user}, who must be able to use it. */
    private Agent agent(McpGrants.Grant grant, String user, String what) {
        String agentId = agentOf(grant);
        if (agentId == null) {
            throw new McpToolException("这次运行不属于任何 Agent，没有记忆可" + what.substring(0, 1));
        }
        try {
            return agents.requireViewer(agentId, user);
        } catch (NotFoundException | ForbiddenException e) {
            throw new McpToolException(e.getMessage());
        }
    }
}
