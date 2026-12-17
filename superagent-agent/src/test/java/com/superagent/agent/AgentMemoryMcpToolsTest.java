package com.superagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** memory_write / memory_forget / memory_search: the chat's agent, or the agent behind a task, over its own facts. */
class AgentMemoryMcpToolsTest {

    private final AgentService agents = mock(AgentService.class);
    private final TaskAgentStore taskAgents = mock(TaskAgentStore.class);
    private final AgentMemoryMcpTools tools = new AgentMemoryMcpTools(agents, taskAgents);
    private final ObjectMapper json = new ObjectMapper();
    private final Agent ada = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, Instant.now(), Instant.now());

    @Test
    void chatsAndTasksWriteForgetAndSearchTheirAgentsMemory() throws Exception {
        assertThat(tools.kinds()).containsExactlyInAnyOrder(McpGrants.Kind.CHAT, McpGrants.Kind.TASK);
        McpGrants.Grant chat = new McpGrants.Grant("t", McpGrants.Kind.CHAT, "alice", null, "a1", "s1", "m1", null);
        when(agents.requireViewer("a1", "alice")).thenReturn(ada);
        Instant now = Instant.now();
        when(agents.writeOwnMemory(ada, "alice", "踩过的坑", "18080 不能随便重启", "chat:s1")).thenReturn(
                new MemoryFact("f1", MemoryScope.AGENT, "a1", "踩过的坑", "18080 不能随便重启",
                        MemoryFact.Status.ACTIVE, "chat:s1", 0.7, false, "alice", null, now, now, null, 0));
        assertThat(tools.call(chat, "memory_write",
                json.readTree("{\"category\":\"踩过的坑\",\"text\":\"18080 不能随便重启\"}")).text())
                .contains("已记进记忆「踩过的坑」（id f1）");
        assertThatThrownBy(() -> tools.call(chat, "memory_write",
                json.readTree("{\"category\":\"x\",\"text\":\"y\",\"scope\":\"project\",\"scope_id\":\"p1\"}")))
                .isInstanceOf(McpToolException.class).hasMessageContaining("scope 只能是 agent 或 task");

        tools.call(chat, "memory_forget", json.readTree("{\"fact_id\":\"f1\"}"));
        verify(agents).deleteFact("a1", "alice", "f1");

        when(agents.searchMemory(eq(ada), eq("alice"), eq("端口"), eq(5))).thenReturn(List.of(new KnowledgeHit("builtin", "内置",
                "memory_fact", "f1", "Ada 的记忆", "踩过的坑", "18080 不能随便重启", null, now, 1.0)));
        assertThat(tools.call(chat, "memory_search", json.readTree("{\"query\":\"端口\",\"limit\":5}")).text())
                .contains("[踩过的坑] 18080 不能随便重启");
        when(agents.searchMemory(eq(ada), eq("alice"), eq("端口"), eq(8))).thenReturn(List.of(new KnowledgeHit(
                "builtin", "内置", "memory_fact", "f1", "Ada 的记忆", "踩过的坑", "18080 不能随便重启", null, now, 1.0)));
        assertThat(tools.call(chat, "memory_search", json.readTree("{\"query\":\"端口\"}")).text())
                .contains("18080 不能随便重启");

        // A task's run writes for the agent that set the task off.
        when(taskAgents.agentOf("t1")).thenReturn(Optional.of("a1"));
        McpGrants.Grant task = new McpGrants.Grant("t", McpGrants.Kind.TASK, "alice", "t1", null, null, null, null);
        tools.call(task, "memory_search", json.readTree("{\"query\":\"端口\"}"));
        verify(agents, org.mockito.Mockito.times(2)).searchMemory(eq(ada), eq("alice"), eq("端口"), eq(8));

        when(agents.requireViewer("a1", "eve")).thenThrow(new NotFoundException("No such agent: a1"));
        McpGrants.Grant eve = new McpGrants.Grant("t", McpGrants.Kind.CHAT, "eve", null, "a1", "s9", "m1", null);
        assertThatThrownBy(() -> tools.call(eve, "memory_write", json.readTree("{\"category\":\"a\",\"text\":\"b\"}")))
                .isInstanceOf(McpToolException.class);
    }

    /** A task no agent set off has no memory: its run isn't offered the tools at all (it could only refuse). */
    @Test
    void onlyAnAgentsRunIsOfferedTheTools() {
        when(taskAgents.agentOf("t1")).thenReturn(Optional.of("a1"));
        when(taskAgents.agentOf("t2")).thenReturn(Optional.empty());
        assertThat(tools.offeredTo(new McpGrants.Grant("t", McpGrants.Kind.CHAT, "alice", null, "a1", "s1", "m1", null))).isTrue();
        assertThat(tools.offeredTo(new McpGrants.Grant("t", McpGrants.Kind.TASK, "alice", "t1", null, null, null, null))).isTrue();
        assertThat(tools.offeredTo(new McpGrants.Grant("t", McpGrants.Kind.TASK, "alice", "t2", null, null, null, null))).isFalse();
        assertThat(tools.tools()).extracting(n -> n.get("name").asText())
                .containsExactlyInAnyOrder("memory_write", "memory_forget", "memory_search");
    }
}
