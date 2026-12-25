package com.superagent.orchestrator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.agent.AgentInviteService;
import com.superagent.agent.AgentService;
import com.superagent.agent.chat.ChatService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.agent.memory.AgentMemoryService;
import com.superagent.api.task.TaskDto;
import com.superagent.api.task.TaskEventDto;
import com.superagent.api.task.TaskMemoryDto;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.runtime.mcp.McpToolResult;
import com.superagent.task.TaskService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** taskReport builds a readable read-only view of another agent's task (conclusion + memory + events). */
class SuperAgentTaskReportTest {

    private static final Instant T = Instant.parse("2026-01-02T00:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final TaskService taskService = mock(TaskService.class);
    private final SuperAgentService service = new SuperAgentService(
            mock(AgentService.class), null, mock(com.superagent.core.chat.ChatStore.class), taskService,
            null, null, null, null, null, mock(AgentInviteService.class),
            mock(ChatService.class), mock(AgentMemoryService.class),
            null, mock(AgentLogService.class), mock(org.springframework.context.ApplicationEventPublisher.class),
            List.of(), 10L, 60L, 200, "Asia/Shanghai");

    // ── taskReport content ────────────────────────────────────────────────────

    @Test
    void includesConclusionMemoryAndEvents() {
        TaskDto dto = mock(TaskDto.class);
        when(dto.id()).thenReturn("t1");
        when(dto.title()).thenReturn("调研报告");
        when(dto.status()).thenReturn("DONE");
        when(dto.progress()).thenReturn(100);
        when(dto.agentName()).thenReturn("Bob");
        when(dto.repo()).thenReturn(null);
        when(dto.error()).thenReturn(null);
        when(taskService.status("t1", "alice")).thenReturn(dto);
        when(taskService.conclusion("t1", "alice")).thenReturn("调研完成，详见文件。");
        when(taskService.activeMemory("t1", "alice")).thenReturn(List.of(
                new TaskMemoryDto("f1", "关键事实", "API 限速 100/min", null, false, false, T, T)));
        when(taskService.eventsBefore(eq("t1"), eq("alice"), eq(Long.MAX_VALUE), eq(30))).thenReturn(List.of(
                new TaskEventDto("tool_call", 1L, "调用了 search", T)));

        String report = service.taskReport("alice", "t1");
        assertThat(report)
                .contains("调研报告", "t1", "DONE", "Bob")
                .contains("## 结论", "调研完成")
                .contains("## 任务工作记忆", "[关键事实] API 限速 100/min")
                .contains("## 最近执行过程", "#1 tool_call 调用了 search");
    }

    @Test
    void noConclusion() {
        TaskDto dto = mock(TaskDto.class);
        when(dto.id()).thenReturn("t2");
        when(dto.title()).thenReturn("待定任务");
        when(dto.status()).thenReturn("RUNNING");
        when(dto.progress()).thenReturn(50);
        when(dto.agentName()).thenReturn(null);
        when(dto.repo()).thenReturn(null);
        when(dto.error()).thenReturn(null);
        when(taskService.status("t2", "alice")).thenReturn(dto);
        when(taskService.conclusion("t2", "alice")).thenReturn(null);
        when(taskService.activeMemory("t2", "alice")).thenReturn(List.of());
        when(taskService.eventsBefore(anyString(), anyString(), anyLong(), anyInt())).thenReturn(List.of());

        String report = service.taskReport("alice", "t2");
        assertThat(report).contains("（暂无结论）").contains("（无）");
    }

    @Test
    void longEventPayloadIsTruncated() {
        TaskDto dto = mock(TaskDto.class);
        when(dto.id()).thenReturn("t3");
        when(dto.title()).thenReturn("T");
        when(dto.status()).thenReturn("DONE");
        when(dto.progress()).thenReturn(100);
        when(dto.agentName()).thenReturn(null);
        when(dto.repo()).thenReturn(null);
        when(dto.error()).thenReturn(null);
        when(taskService.status("t3", "alice")).thenReturn(dto);
        when(taskService.conclusion("t3", "alice")).thenReturn("ok");
        when(taskService.activeMemory("t3", "alice")).thenReturn(List.of());
        String longPayload = "X".repeat(500);
        when(taskService.eventsBefore(anyString(), anyString(), anyLong(), anyInt())).thenReturn(List.of(
                new TaskEventDto("tool_call", 1L, longPayload, T)));

        String report = service.taskReport("alice", "t3");
        assertThat(report).contains("…"); // truncated
        // The event line must stay within budget
        int start = report.indexOf("#1 tool_call");
        int end = report.indexOf('\n', start);
        int lineLen = end < 0 ? report.substring(start).length() : end - start;
        assertThat(lineLen).isLessThanOrEqualTo(320); // "#1 tool_call " (13) + 300 + "…" (1)
    }

    @Test
    void totalLengthTruncatedWithHint() {
        TaskDto dto = mock(TaskDto.class);
        when(dto.id()).thenReturn("t4");
        when(dto.title()).thenReturn("大任务");
        when(dto.status()).thenReturn("DONE");
        when(dto.progress()).thenReturn(100);
        when(dto.agentName()).thenReturn(null);
        when(dto.repo()).thenReturn(null);
        when(dto.error()).thenReturn(null);
        when(taskService.status("t4", "alice")).thenReturn(dto);
        when(taskService.conclusion("t4", "alice")).thenReturn("C".repeat(2000));
        when(taskService.activeMemory("t4", "alice")).thenReturn(List.of(
                new TaskMemoryDto("f1", "cat", "M".repeat(300), null, false, false, T, T)));
        // 30 events, each with ~200-char payload
        List<TaskEventDto> events = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i++) {
            events.add(new TaskEventDto("step", (long) i, "P".repeat(200), T));
        }
        when(taskService.eventsBefore(anyString(), anyString(), anyLong(), anyInt())).thenReturn(events);

        String report = service.taskReport("alice", "t4");
        assertThat(report).contains("（内容较长已截断");
        assertThat(report.length()).isLessThanOrEqualTo(6100); // 6000 + truncation hint
    }

    // ── SuperAgentTools routing ───────────────────────────────────────────────

    @Test
    void toolsListContainsGetTaskReport() {
        SuperAgentTools tools = new SuperAgentTools(mock(SuperAgentService.class), null);
        assertThat(tools.tools()).extracting(n -> n.get("name").asText())
                .contains("get_task_report");
        assertThat(SuperAgentTools.NAMES).contains("get_task_report", "memory_search", "memory_write", "memory_forget");
    }

    @Test
    void getTaskReportIsDelegatedToService() throws Exception {
        SuperAgentService mockSvc = mock(SuperAgentService.class);
        when(mockSvc.taskReport("ada", "t1")).thenReturn("## 结论\n搞定了");
        SuperAgentTools tools = new SuperAgentTools(mockSvc, null);
        McpGrants.Grant grant = new McpGrants.Grant("tok", McpGrants.Kind.SUPER, "ada", null, "sa", "s", "m", null);

        String result = tools.call(grant, "get_task_report", JSON.readTree("{\"id\":\"t1\"}")).text();
        assertThat(result).contains("搞定了");
    }

    @Test
    void getTaskReportRequiresId() throws Exception {
        SuperAgentTools tools = new SuperAgentTools(mock(SuperAgentService.class), null);
        McpGrants.Grant grant = new McpGrants.Grant("tok", McpGrants.Kind.SUPER, "ada", null, "sa", "s", "m", null);
        McpToolResult result = tools.call(grant, "get_task_report", JSON.createObjectNode());
        assertThat(result.error()).isTrue();
        assertThat(result.text()).contains("缺少参数");
    }

    @Test
    void backgroundToolsContainGetTaskReportAndMemoryTools() {
        assertThat(SuperAgentService.BACKGROUND_TOOLS)
                .contains("mcp__superagent__get_task_report",
                        "mcp__superagent__memory_search",
                        "mcp__superagent__memory_write",
                        "mcp__superagent__memory_forget");
    }
}
