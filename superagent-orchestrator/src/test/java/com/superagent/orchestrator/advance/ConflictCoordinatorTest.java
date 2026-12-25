package com.superagent.orchestrator.advance;

import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectItemKind;
import com.superagent.core.project.ProjectItemStore;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmGate;
import com.superagent.core.task.AssigneeType;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskDependency;
import com.superagent.core.task.TaskDependencyStore;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.task.TaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Parallel tasks on one repository are ordered (or the owner is told), bounded and only by the owner's rule. */
class ConflictCoordinatorTest {

    private final ProjectStore projects = mock(ProjectStore.class);
    private final ProjectItemStore items = mock(ProjectItemStore.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final TaskService taskService = mock(TaskService.class);
    private final TaskDependencyStore dependencies = mock(TaskDependencyStore.class);
    private final ProxyConfirmGate rules = mock(ProxyConfirmGate.class);
    private final AdvancementStore runs = mock(AdvancementStore.class);
    private final NoticeStore notices = mock(NoticeStore.class);
    private final ConflictCoordinator coordinator =
            new ConflictCoordinator(projects, items, tasks, taskService, dependencies, rules, runs, notices);
    private final Instant now = Instant.parse("2026-12-22T10:00:00Z");

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        when(projects.list()).thenReturn(List.of(
                new Project("p1", "项目甲", null, "alice", ProjectStatus.ACTIVE, now, now, null)));
        when(items.items(ProjectItemKind.TASK, "p1")).thenReturn(List.of("t1", "t2", "t3"));
        when(dependencies.all()).thenReturn(List.of());
        when(notices.findByKey(any(), any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private Task task(String id, String repo, TaskStatus status, Instant createdAt) {
        Task t = mock(Task.class);
        when(t.id()).thenReturn(id);
        when(t.title()).thenReturn("任务" + id);
        when(t.repo()).thenReturn(repo);
        when(t.status()).thenReturn(status);
        when(t.createdAt()).thenReturn(createdAt);
        when(t.assigneeType()).thenReturn(AssigneeType.AGENT);
        when(t.workspaceDir()).thenReturn(status == TaskStatus.PENDING ? null : "/w/" + id);
        when(tasks.findTask(id)).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    void parallelTasksOnOneRepositoryArePutInOrderWhenTheRuleAllows() {
        task("t1", "repo-a", TaskStatus.PENDING, now);
        task("t2", "repo-a/", TaskStatus.PENDING, now.plusSeconds(10));
        task("t3", "repo-b", TaskStatus.PENDING, now);
        when(rules.decide("alice", "p1", ConfirmType.TASK_PARAMS, "conflict", "p1:repo-a", Map.of("openParams", 0)))
                .thenReturn(new ProxyConfirmGate.Decision(true, "按规则排", "rec-1"));

        coordinator.tick(now);

        verify(taskService).waitFor("t2", "t1", "alice");
        ArgumentCaptor<AdvancementRun> run = ArgumentCaptor.forClass(AdvancementRun.class);
        verify(runs).log(run.capture());
        assertThat(run.getValue().type()).isEqualTo(WorkItemType.PROJECT);
        assertThat(run.getValue().action()).isEqualTo(AdvanceAction.ORDER);
        assertThat(run.getValue().detail()).isEqualTo("t2->t1");
        assertThat(run.getValue().reason()).contains("repo-a");
        verify(notices, never()).save(any());
    }

    @Test
    void anUnstartedTaskWaitsForTheRunningOneAndTasksAlreadyWaitingAreLeftAlone() {
        Task t1 = task("t1", "repo-a", TaskStatus.PENDING, now.minusSeconds(100));
        task("t2", "repo-a", TaskStatus.RUNNING, now);
        when(items.items(ProjectItemKind.TASK, "p1")).thenReturn(List.of("t1", "t2"));
        when(rules.decide(any(), any(), any(), any(), any(), any()))
                .thenReturn(new ProxyConfirmGate.Decision(true, "按规则排", "rec-1"));

        coordinator.tick(now);

        verify(taskService).waitFor("t1", "t2", "alice");

        // A third task that waits for t1 is fine: once ordered, nothing more is added.
        when(tasks.findTask("t1")).thenReturn(Optional.of(t1));
        when(dependencies.all()).thenReturn(List.of(new TaskDependency("t2", "t1", now, null)));
        ConflictCoordinator later = new ConflictCoordinator(projects, items, tasks, taskService, dependencies, rules,
                runs, notices);
        later.tick(now.plusSeconds(120));
        verify(taskService, org.mockito.Mockito.times(1)).waitFor(any(), any(), any());
    }

    @Test
    void withoutTheRuleTheOwnerIsNudgedOnceADayAndNothingChanges() {
        task("t1", "repo-a", TaskStatus.PENDING, now);
        task("t2", "repo-a", TaskStatus.PENDING, now.plusSeconds(10));
        when(rules.decide("alice", "p1", ConfirmType.TASK_PARAMS, "conflict", "p1:repo-a", Map.of("openParams", 0)))
                .thenReturn(ProxyConfirmGate.Decision.refer(null));

        coordinator.tick(now);

        verify(taskService, never()).waitFor(any(), any(), any());
        verify(runs, never()).log(any());
        ArgumentCaptor<Notice> saved = ArgumentCaptor.forClass(Notice.class);
        verify(notices).save(saved.capture());
        assertThat(saved.getValue().title()).contains("项目甲", "排个先后");
        assertThat(saved.getValue().body()).contains("repo-a");

        String day = String.valueOf(now.getEpochSecond() / 86_400);
        when(notices.findByKey("alice", "conflict:p1:repo-a:" + day)).thenReturn(Optional.of(mock(Notice.class)));
        coordinator.tick(now.plusSeconds(120));
        verify(notices, org.mockito.Mockito.times(1)).save(any());
    }

    @Test
    void tasksAlreadyRunningSideBySideAreHandedToTheOwnerAndTasksOutsideRepositoriesIgnored() {
        task("t1", "repo-a", TaskStatus.RUNNING, now);
        task("t2", "repo-a", TaskStatus.RUNNING, now.plusSeconds(5));
        task("t3", " ", TaskStatus.RUNNING, now.minusSeconds(50));

        coordinator.tick(now);

        verify(taskService, never()).waitFor(any(), any(), any());
        verify(rules, never()).decide(any(), any(), any(), any(), any(), any());
        ArgumentCaptor<Notice> saved = ArgumentCaptor.forClass(Notice.class);
        verify(notices).save(saved.capture());
        assertThat(saved.getValue().title()).contains("并行跑");
        assertThat(saved.getValue().body()).contains("repo-a");
    }

    @Test
    void aRepositoryAloneOrACommonRepositorySpellingIsHandled() {
        task("t1", "https://git.example.test/team/app.git", TaskStatus.PENDING, now);
        task("t2", "https://git.example.test/team/app", TaskStatus.PENDING, now.plusSeconds(5));
        when(items.items(ProjectItemKind.TASK, "p1")).thenReturn(List.of("t1", "t2"));
        when(rules.decide(any(), any(), any(), any(), eq("p1:https://git.example.test/team/app"), any()))
                .thenReturn(new ProxyConfirmGate.Decision(true, "按规则排", "rec-1"));

        coordinator.tick(now);

        verify(taskService).waitFor("t2", "t1", "alice");
    }
}
