package com.superagent.insight;

import com.superagent.api.insight.InsightDtos;
import com.superagent.api.usage.UsageDtos;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentMemberStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.org.OrgStore;
import com.superagent.core.proxyconfirm.ProxyConfirmRecord;
import com.superagent.core.proxyconfirm.ProxyConfirmStore;
import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionQuery;
import com.superagent.core.security.AgentActionRecorder;
import com.superagent.core.security.AgentActionStats;
import com.superagent.core.security.AgentActionStore;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.usage.UsageGroup;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.cost.usage.TokenUsageService;
import com.superagent.platform.connector.ConnectorService;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.settings.SettingsService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.skills.SkillService;
import com.superagent.task.TaskService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityServiceTest {

    private final AgentActionStore actions = mock(AgentActionStore.class);
    private final AgentActionRecorder recorder = mock(AgentActionRecorder.class);
    private final AgentStore agentStore = mock(AgentStore.class);
    private final AgentMemberStore members = mock(AgentMemberStore.class);
    private final UserStore users = mock(UserStore.class);
    private final OrgStore orgStore = mock(OrgStore.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final TaskAgentStore taskAgents = mock(TaskAgentStore.class);
    private final TaskService taskService = mock(TaskService.class);
    private final TokenUsageService usage = mock(TokenUsageService.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final AuditService audit = mock(AuditService.class);
    private final AgentLogService agentLog = mock(AgentLogService.class);
    private final ProxyConfirmStore confirms = mock(ProxyConfirmStore.class);
    private final SkillService skills = mock(SkillService.class);
    private final ConnectorService connectors = mock(ConnectorService.class);
    private final com.superagent.runtime.mcp.McpGrants grants = mock(com.superagent.runtime.mcp.McpGrants.class);
    private final SecurityService service = new SecurityService(actions, recorder, agentStore, members, users, orgStore, tasks,
            taskAgents, taskService, usage, settings, audit, agentLog, confirms, skills, connectors);

    @org.junit.jupiter.api.BeforeEach
    void wireGrants() {
        service.setGrants(grants);
    }

    @Test
    void behaviorOverviewMergesActionsAndUsagePerAgent() {
        Instant t = Instant.parse("2026-12-22T08:00:00Z");
        when(settings.reportingZone(null)).thenReturn(ZoneOffset.UTC);
        when(agentStore.list()).thenReturn(List.of(
                new Agent("ag1", "周报助手", "📝", null, null, "m1", AgentStatus.ACTIVE, "ada", AgentKind.STANDARD, t, t),
                new Agent("ag2", "SuperAgent", null, null, null, null, AgentStatus.ACTIVE, "bob", AgentKind.SUPER, t, t)));
        when(actions.stats(any(), any(), any(), any())).thenReturn(List.of(
                new AgentActionStats("ag1", "ada", 10, 4, 6, 2, 1, 1, t)));
        when(usage.breakdown(any(), any(), any(), eq(UsageGroup.AGENT))).thenReturn(List.of(
                new UsageDtos.Total("ag1", "ag1", 0, 0, 0, 0, 0, 0, 1.5, false, 5, List.of("m1"), t),
                new UsageDtos.Total("ag2", "ag2", 0, 0, 0, 0, 0, 0, null, false, 2, List.of(), t)));
        when(users.listUsers()).thenReturn(List.of(
                new User("ada", "ada", "Ada", Set.of("USER"), true, null, null, null, UserSource.LOCAL, t, t)));
        when(members.members("ag1")).thenReturn(List.of());
        when(recorder.dropped()).thenReturn(3L);
        when(tasks.listTasks()).thenReturn(List.of());

        InsightDtos.SecurityAgents page = service.agents(t.minusSeconds(3600), t.plusSeconds(60), null, null);

        assertThat(page.dropped()).isEqualTo(3);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0)).satisfies(a -> {
            assertThat(a.agentId()).isEqualTo("ag1");
            assertThat(a.name()).isEqualTo("周报助手");
            assertThat(a.ownerName()).isEqualTo("Ada");
            assertThat(a.externalWrites()).isEqualTo(4);
            assertThat(a.externalReads()).isEqualTo(6);
            assertThat(a.blocked()).isEqualTo(2);
            assertThat(a.turns()).isEqualTo(5);
            assertThat(a.costUsd()).isEqualTo(1.5);
        });
        assertThat(page.items().get(1)).satisfies(a -> {
            assertThat(a.agentId()).isEqualTo("ag2");
            assertThat(a.kind()).isEqualTo("superagent");
        });
    }

    @Test
    void suspendStopsRunningTasksAndWritesAnAuditEvent() {
        Instant t = Instant.parse("2026-12-22T08:00:00Z");
        Agent agent = new Agent("ag1", "导出助手", "📤", null, null, "m1", AgentStatus.ACTIVE, "ada", AgentKind.STANDARD, t, t);
        when(agentStore.find("ag1")).thenReturn(Optional.of(agent), Optional.of(agent.withStatus(AgentStatus.SUSPENDED)));
        when(settings.reportingZone(null)).thenReturn(ZoneOffset.UTC);
        when(settings.get()).thenReturn(new com.superagent.api.settings.SystemSettingsDto(null, null, null));
        when(users.listUsers()).thenReturn(List.of());
        com.superagent.api.task.TaskDto running = mock(com.superagent.api.task.TaskDto.class);
        when(running.id()).thenReturn("t1");
        when(running.status()).thenReturn("RUNNING");
        when(running.createdBy()).thenReturn("ada");
        com.superagent.api.task.TaskDto done = mock(com.superagent.api.task.TaskDto.class);
        when(done.id()).thenReturn("t2");
        when(done.status()).thenReturn("DONE");
        when(taskService.listForAgent("ag1")).thenReturn(List.of(running, done));

        InsightDtos.AgentProfile profile = service.suspend("ag1", "admin1");

        assertThat(profile.status()).isEqualTo("SUSPENDED");
        verify(agentStore).update(argThat(
                a -> a.id().equals("ag1") && a.status() == AgentStatus.SUSPENDED));
        verify(taskService).stop("t1", "ada");
        verify(taskService, never()).stop(eq("t2"), any());
        verify(grants).revokeByAgent("ag1");
        verify(audit).record(eq("admin1"), eq("security.agent.suspend"), eq("agent"), eq("ag1"), eq("导出助手"),
                contains("stopped 1 task"));
    }

    @Test
    void confirmationsListProxyRecordsWithinThePeriod() {
        Instant t = Instant.parse("2026-12-22T08:00:00Z");
        when(users.listUsers()).thenReturn(List.of(
                new User("ada", "ada", "Ada", Set.of("USER"), true, null, null, null, UserSource.LOCAL, t, t)));
        ProxyConfirmRecord inside = new ProxyConfirmRecord("r1", "ada", "p1",
                com.superagent.core.proxyconfirm.ConfirmType.TASK_PARAMS, "task", "t1", "all clear", true, "confirmed", t);
        ProxyConfirmRecord outside = new ProxyConfirmRecord("r2", "ada", "p1",
                com.superagent.core.proxyconfirm.ConfirmType.TASK_PARAMS, "task", "t2", "old", true, "confirmed", t.minusSeconds(9_000));
        when(confirms.records(null, 500)).thenReturn(List.of(inside, outside));
        when(tasks.findTask("t1")).thenReturn(Optional.of(task("t1", "整理 Q4 应收", t)));
        when(taskService.waitingTasks()).thenReturn(List.of());

        InsightDtos.Confirmations c = service.confirmations(t.minusSeconds(3600), t.plusSeconds(60));

        assertThat(c.proxy()).singleElement().satisfies(r -> {
            assertThat(r.id()).isEqualTo("r1");
            assertThat(r.ownerName()).isEqualTo("Ada");
            assertThat(r.objectName()).isEqualTo("整理 Q4 应收");
        });
        assertThat(c.handovers()).isEmpty();
    }

    @Test
    void handoversIncludeTasksWaitingOnTheirOwner() {
        Instant t = Instant.parse("2026-12-22T08:00:00Z");
        Task task = task("t1", "周报", t);
        when(taskService.waitingTasks()).thenReturn(List.of(new TaskService.WaitingTask(task, null,
                new com.superagent.api.task.TaskCardDto.Question("q1", "检查用尽了，是否继续？", t),
                WaitKind.CHECK_EXHAUSTED, "继续", "verify")));
        when(users.listUsers()).thenReturn(List.of());
        when(confirms.records(null, 500)).thenReturn(List.of());

        InsightDtos.Confirmations c = service.confirmations(t.minusSeconds(3600), t.plusSeconds(60));

        assertThat(c.handovers()).singleElement().satisfies(h -> {
            assertThat(h.taskId()).isEqualTo("t1");
            assertThat(h.waitKind()).isEqualTo("CHECK_EXHAUSTED");
            assertThat(h.reason()).isEqualTo("检查用尽了，是否继续？");
        });
    }

    private static Task task(String id, String title, Instant t) {
        return new Task(id, title, "brief", com.superagent.core.task.TaskSource.TASK_FORM, null, null, "general",
                TaskStatus.NEEDS_CONFIRMATION, 50, java.math.BigDecimal.ZERO, "m1", com.superagent.core.chat.AgentType.CLAUDE,
                "/ws", "ada", null, t, t, null, t, null);
    }
}
