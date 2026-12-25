package com.superagent.insight;

import com.superagent.api.insight.InsightDtos;
import com.superagent.api.usage.UsageDtos;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.audit.AuditEventStore;
import com.superagent.core.org.OrgStore;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmRecord;
import com.superagent.core.proxyconfirm.ProxyConfirmStore;
import com.superagent.core.security.AgentAction;
import com.superagent.core.security.AgentActionRecorder;
import com.superagent.core.security.AgentActionStore;
import com.superagent.core.security.AgentActionSystemCount;
import com.superagent.core.security.AgentActionToolCount;
import com.superagent.core.task.TaskStore;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.cost.usage.TokenUsageService;
import com.superagent.platform.settings.AuditService;
import com.superagent.platform.settings.SettingsService;
import com.superagent.task.TaskService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DashboardServiceTest {

    private final TokenUsageService usage = mock(TokenUsageService.class);
    private final AgentActionStore actions = mock(AgentActionStore.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final TaskService taskService = mock(TaskService.class);
    private final AgentStore agents = mock(AgentStore.class);
    private final UserStore users = mock(UserStore.class);
    private final ProxyConfirmStore confirms = mock(ProxyConfirmStore.class);
    private final OrgStore org = mock(OrgStore.class);
    private final ProjectStore projects = mock(ProjectStore.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final AuditService audit = mock(AuditService.class);
    private final DashboardService service = new DashboardService(usage, actions, tasks, taskService, agents, users,
            confirms, org, projects, settings, audit);

    @Test
    void dashboardShowsActivityAndAlertsFromTheSharedRules() {
        Instant now = Instant.now();
        when(settings.reportingZone(null)).thenReturn(ZoneOffset.UTC);
        when(settings.displayCurrency()).thenReturn("USD");
        when(settings.spendAnomalyFactor()).thenReturn(3.0);
        when(settings.spendAnomalyMinUsd()).thenReturn(20.0);
        when(usage.totalBetween(any(), any(), any(), any())).thenReturn(
                new UsageDtos.Total("total", "total", 0, 0, 0, 0, 0, 1234, 12.0, false, 1, List.of(), now));
        when(usage.breakdown(any(), any(), any(), any())).thenReturn(List.of());
        when(usage.chatReplies(any(), any())).thenReturn(7L);
        when(usage.peopleAnalytics(any(), any(), any(), any(), any())).thenReturn(
                new UsageDtos.AnalyticsPeople(List.of(), 0, 0.0, 1, false, "USD", 1.0));
        when(tasks.listTasks()).thenReturn(List.of());
        when(agents.list()).thenReturn(List.of(
                new Agent("ag1", "数据导出助手", null, null, null, null, AgentStatus.ACTIVE, "ada", AgentKind.STANDARD, now, now)));
        when(users.listUsers()).thenReturn(List.of(
                new User("ada", "ada", "Ada", Set.of("USER"), true, null, null, null, UserSource.LOCAL, now, now)));
        when(org.memberships()).thenReturn(List.of());
        when(org.departments()).thenReturn(List.of());
        when(projects.list()).thenReturn(List.of());
        when(audit.list(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new AuditEventStore.AuditPage(List.of(), 0, 1, 20));
        when(actions.systemCounts(any(), any(), isNull(), isNull())).thenReturn(List.of(
                new AgentActionSystemCount("feishu_doc", "write", "ok", 3),
                new AgentActionSystemCount("feishu_doc", "write", "blocked", 1)));
        when(actions.query(any())).thenReturn(List.of(new AgentAction("a1", now, "ada", "ag1", "task", null, "t1", null,
                "egress", "connect", AgentAction.WRITE, "api.unknown-host.io", AgentAction.BLOCKED, "not allowed", null)));
        when(actions.toolCounts(any(), any(), eq(Set.of(AgentAction.DENIED)), isNull(), isNull())).thenReturn(List.of(
                new AgentActionToolCount("ag1", "company_mcp", "crm.update_customer", AgentAction.DENIED, "no permission", 4, now)));
        when(confirms.records(null, 300)).thenReturn(List.of(new ProxyConfirmRecord("r1", "ada", "p1",
                ConfirmType.TASK_PARAMS, "task", "t1", "ok", true, "confirmed", now)));
        when(taskService.waitingTasks()).thenReturn(List.of());

        InsightDtos.Dashboard d = service.dashboard(now.minus(java.time.Duration.ofDays(3)), now);

        assertThat(d.spend().costUsd()).isEqualTo(12.0);
        assertThat(d.spend().totalTokens()).isEqualTo(1234);
        assertThat(d.daily30()).hasSize(30); // the chart stays fixed to 30 days
        assertThat(d.activity().externalWrites()).isEqualTo(3);
        assertThat(d.activity().writesBySystem()).containsEntry("feishu_doc", 3);
        assertThat(d.activity().blockedOps()).isEqualTo(1);
        assertThat(d.activity().chatReplies()).isEqualTo(7);
        assertThat(d.alerts()).extracting(InsightDtos.Alert::type)
                .contains("egress", "permission", "confirm");
        assertThat(d.alerts()).anySatisfy(a -> {
            assertThat(a.type()).isEqualTo("egress");
            assertThat(a.severity()).isEqualTo("high");
            assertThat(a.title()).contains("数据导出助手").contains("api.unknown-host.io");
        });
        assertThat(d.alerts()).anySatisfy(a -> {
            assertThat(a.type()).isEqualTo("permission");
            assertThat(a.title()).contains("crm.update_customer").contains("4");
        });
    }
}
