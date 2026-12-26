package com.superagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.error.ForbiddenException;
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
        assertThat(tools.kinds()).containsExactlyInAnyOrder(McpGrants.Kind.CHAT, McpGrants.Kind.TASK, McpGrants.Kind.SUPER);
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
                .isInstanceOf(McpToolException.class).hasMessageContaining("scope 只能是 agent、task 或 user");

        tools.call(chat, "memory_forget", json.readTree("{\"fact_id\":\"f1\"}"));
        verify(agents).deleteFact("a1", "alice", "f1");

        when(agents.searchMemory(eq(ada), eq("alice"), eq("端口"), eq(5))).thenReturn(List.of(new KnowledgeHit("builtin", "内置",
                "memory_fact", "f1", "Ada 的记忆", "踩过的坑", "18080 不能随便重启", null, now, 1.0)));
        assertThat(tools.call(chat, "memory_search", json.readTree("{\"query\":\"端口\",\"limit\":5}")).text())
                .contains("[踩过的坑] 18080 不能随便重启").doesNotContain("Ada 的记忆");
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

    /** The SuperAgent reads across the user's agents (labelled by source), but writes only its own memory. */
    @Test
    void superAgentSearchesAcrossAgentsAndWritesOnlyItsOwn() throws Exception {
        Instant now = Instant.parse("2026-01-02T03:04:05Z");
        Agent sa = new Agent("sa", "SuperAgent", null, null, null, null, AgentStatus.ACTIVE, "alice",
                AgentKind.SUPER, now, now);
        McpGrants.Grant grant = new McpGrants.Grant("t", McpGrants.Kind.SUPER, "alice", null, "sa", "s1", "m1", null);
        when(agents.requireViewer("sa", "alice")).thenReturn(sa);
        when(agents.searchMemoryAcrossAgents(sa, "alice", "端口", 8)).thenReturn(List.of(new KnowledgeHit("builtin", "内置",
                "memory_fact", "memory_fact:f2#0", "Bob 的记忆", "踩过的坑", "端口要避开 18080", null, now, 1.0)));
        assertThat(tools.call(grant, "memory_search", json.readTree("{\"query\":\"端口\"}")).text())
                .contains("Bob 的记忆", "[踩过的坑] 端口要避开 18080", "2026-01-02");
        verify(agents, org.mockito.Mockito.never()).searchMemory(any(), anyString(), anyString(), anyInt());

        when(agents.searchMemoryAcrossAgents(sa, "alice", "秘密", 8)).thenReturn(List.of());
        assertThat(tools.call(grant, "memory_search", json.readTree("{\"query\":\"秘密\"}")).text())
                .isEqualTo("记忆里没有相关的条目。");

        assertThatThrownBy(() -> tools.call(grant, "memory_write",
                json.readTree("{\"category\":\"x\",\"text\":\"y\",\"scope_id\":\"a1\"}")))
                .isInstanceOf(McpToolException.class).hasMessageContaining("只能写你自己这个 Agent 的记忆");
        when(agents.writeOwnMemory(sa, "alice", "关键事实", "用户偏好深色主题", "chat:s1")).thenReturn(
                new MemoryFact("f9", MemoryScope.AGENT, "sa", "关键事实", "用户偏好深色主题",
                        MemoryFact.Status.ACTIVE, "chat:s1", 0.7, false, "alice", null, now, now, null, 0));
        assertThat(tools.call(grant, "memory_write",
                json.readTree("{\"category\":\"关键事实\",\"text\":\"用户偏好深色主题\"}")).text())
                .contains("已记进记忆「关键事实」（id f9）");
    }

    /** The user's own memory: read-only for a regular agent, writable by its SuperAgent; never forgotten by an agent. */
    @Test
    void userMemoryIsReadOnlyForRegularAgentsAndWritableOnlyByTheSuperAgent() throws Exception {
        Instant now = Instant.parse("2026-01-02T03:04:05Z");
        McpGrants.Grant chat = new McpGrants.Grant("t", McpGrants.Kind.CHAT, "alice", null, "a1", "s1", "m1", null);
        when(agents.requireViewer("a1", "alice")).thenReturn(ada);

        assertThatThrownBy(() -> tools.call(chat, "memory_write",
                json.readTree("{\"category\":\"用户偏好\",\"text\":\"喜欢深色主题\",\"scope\":\"user\"}")))
                .isInstanceOf(McpToolException.class).hasMessageContaining("只有 SuperAgent 才能写人的记忆");

        when(agents.searchMemory(eq(ada), eq("alice"), eq("主题"), eq(8))).thenReturn(List.of(
                new KnowledgeHit("builtin", "内置", "memory_fact", "memory_fact:u1#0", "人的记忆", "用户偏好",
                        "喜欢深色主题", null, now, 1.0),
                new KnowledgeHit("builtin", "内置", "memory_fact", "memory_fact:f1#0", "Ada 的记忆", "踩过的坑",
                        "端口要避开 18080", null, now, 1.0)));
        assertThat(tools.call(chat, "memory_search", json.readTree("{\"query\":\"主题\"}")).text())
                .contains("- 人的记忆 [用户偏好] 喜欢深色主题（2026-01-02）")
                .contains("- [踩过的坑] 端口要避开 18080")
                .doesNotContain("Ada 的记忆");

        org.mockito.Mockito.doThrow(
                new ForbiddenException("这是人的记忆，只能由本人在个人设置里管理，Agent 不能修改或删除"))
                .when(agents).deleteFact("a1", "alice", "u1");
        assertThatThrownBy(() -> tools.call(chat, "memory_forget", json.readTree("{\"fact_id\":\"u1\"}")))
                .isInstanceOf(McpToolException.class).hasMessageContaining("只能由本人");

        Agent sa = new Agent("sa", "SuperAgent", null, null, null, null, AgentStatus.ACTIVE, "alice",
                AgentKind.SUPER, now, now);
        McpGrants.Grant superGrant = new McpGrants.Grant("t", McpGrants.Kind.SUPER, "alice", null, "sa", "s1", "m1", null);
        when(agents.requireViewer("sa", "alice")).thenReturn(sa);
        when(agents.writeUserMemory(sa, "alice", "用户偏好", "喜欢深色主题", "chat:s1")).thenReturn(
                new MemoryFact("u1", MemoryScope.USER, "alice", "用户偏好", "喜欢深色主题",
                        MemoryFact.Status.ACTIVE, "chat:s1", 1.0, true, "alice", null, now, now, null, 0));
        assertThat(tools.call(superGrant, "memory_write",
                json.readTree("{\"category\":\"用户偏好\",\"text\":\"喜欢深色主题\",\"scope\":\"user\"}")).text())
                .contains("已记进人的记忆「用户偏好」（id u1）");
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
