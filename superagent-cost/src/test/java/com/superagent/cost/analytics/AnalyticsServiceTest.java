package com.superagent.cost.analytics;

import com.superagent.api.analytics.AnalyticsDto;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.automation.AutomationStore;
import com.superagent.core.chat.AgentType;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskSource;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.usage.UsageRecord;
import com.superagent.core.usage.UsageStore;
import com.superagent.core.user.UserStore;
import com.superagent.cost.ModelPriceService;
import com.superagent.cost.usage.TokenUsageService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnalyticsServiceTest {

    @Test
    void overviewReadsSpendFromTheUsageLedgerIncludingChats() {
        Instant now = Instant.now();
        List<UsageRecord> rows = new ArrayList<>();
        // A task run in project p1, and a chat run outside any project: both count as spend (task.spend no longer does).
        rows.add(new UsageRecord("u1", now.minusSeconds(120), "ada", "task", "ag", "t1", "s1", "claude", "m1", 100, 0, 0, 0,
                10, 0, 100, 1.5, null, null, "p1", null, 0, 0, 0, null));
        rows.add(new UsageRecord("u2", now.minusSeconds(60), "ada", "chat", "ag", null, "s2", "claude", "m2", 100, 0, 0, 0,
                10, 0, 100, 2.5, null, "m1", null, null, 0, 0, 0, null));
        UsageStore usageStore = new UsageStore() {
            @Override public void save(UsageRecord r) { rows.add(r); }
            @Override public UsageRecord latestChatTurn(String sessionId) { return null; }
            @Override public List<UsageRecord> forTask(String taskId) { return List.of(); }
            @Override public List<UsageRecord> between(String user, Instant from, Instant to) {
                return rows.stream().filter(r -> !r.at().isBefore(from) && r.at().isBefore(to)).toList();
            }
        };
        TaskStore tasks = mock(TaskStore.class);
        when(tasks.listTasks()).thenReturn(List.of(
                new Task("t1", "t1", "brief", TaskSource.TASK_FORM, null, null, "general", TaskStatus.DONE, 100,
                        new BigDecimal("99.00"), "m1", AgentType.CLAUDE, "/ws", "ada", null, now, now, now, now, null),
                new Task("t2", "t2", "brief", TaskSource.TASK_FORM, null, null, "general", TaskStatus.ERROR, 100,
                        BigDecimal.ZERO, "m1", AgentType.CLAUDE, "/ws", "ada", null, now, now, now, now, null)));
        UserStore users = mock(UserStore.class);
        when(users.listUsers()).thenReturn(List.of());
        AgentStore agents = mock(AgentStore.class);
        when(agents.list()).thenReturn(List.of());
        AutomationStore automations = mock(AutomationStore.class);
        when(automations.list()).thenReturn(List.of());
        ProjectStore projectStore = mock(ProjectStore.class);
        when(projectStore.list()).thenReturn(List.of(
                new Project("p1", "Alpha", null, "ada", ProjectStatus.ACTIVE, now, now, null)));

        TokenUsageService usage = new TokenUsageService(usageStore, mock(ModelPriceService.class), agents, users, tasks);
        AnalyticsService service = new AnalyticsService(users, agents, automations, tasks, usage);
        service.setProjectStore(projectStore);

        AnalyticsDto dto = service.overview(14, ZoneId.of("Asia/Shanghai"));

        assertThat(dto.spend()).isEqualByComparingTo("4.00");
        assertThat(dto.tasksDone()).isEqualTo(1);
        assertThat(dto.tasksFailed()).isEqualTo(1);
        assertThat(dto.models()).extracting(AnalyticsDto.ModelUsage::model).containsExactly("m2", "m1");
        assertThat(dto.models().get(0).spend()).isEqualByComparingTo("2.50");
        assertThat(dto.projects()).extracting(AnalyticsDto.ProjectUsage::projectId).containsExactlyInAnyOrder("p1", null);
        assertThat(dto.projects().stream().filter(p -> "p1".equals(p.projectId())).findFirst().orElseThrow().name())
                .isEqualTo("Alpha");
    }
}
