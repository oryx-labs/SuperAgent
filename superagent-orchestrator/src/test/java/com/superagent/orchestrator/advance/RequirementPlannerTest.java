package com.superagent.orchestrator.advance;

import com.superagent.api.task.CreateTaskRequest;
import com.superagent.api.task.TaskDto;
import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmGate;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.requirement.RequirementOrigin;
import com.superagent.core.requirement.RequirementPriority;
import com.superagent.core.requirement.RequirementSource;
import com.superagent.core.requirement.RequirementStatus;
import com.superagent.core.tenant.TenantContext;
import com.superagent.orchestrator.ProxyConfirmService;
import com.superagent.project.ProjectService;
import com.superagent.requirement.RequirementService;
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


/** The project SuperAgent's planning slice: a ready requirement becomes a task, or the owner is nudged to start it. */
class RequirementPlannerTest {

    private final ProjectStore projects = mock(ProjectStore.class);
    private final ProjectService projectService = mock(ProjectService.class);
    private final RequirementService requirements = mock(RequirementService.class);
    private final TaskService tasks = mock(TaskService.class);
    private final ProxyConfirmService rules = mock(ProxyConfirmService.class);
    private final AdvancementStore runs = mock(AdvancementStore.class);
    private final NoticeStore notices = mock(NoticeStore.class);
    private final RequirementPlanner planner =
            new RequirementPlanner(projects, projectService, requirements, tasks, rules, runs, notices);
    private final Instant now = Instant.now();
    private final Requirement ready = new Requirement("r1", "p1", RequirementSource.BUILTIN, "7", "做登录页",
            "支持手机号登录", null, RequirementStatus.TODO, null, null, RequirementPriority.HIGH, true,
            RequirementOrigin.MANUAL, "alice", "alice", null, List.of(), now, now);

    @BeforeEach
    void inCompany() {
        TenantContext.set("acme");
        when(projects.list()).thenReturn(List.of(
                new Project("p1", "项目甲", null, "alice", ProjectStatus.ACTIVE, now, now, null)));
        when(projectService.leadOf("p1")).thenReturn("lead-1");
        when(requirements.readyToPlan("p1")).thenReturn(List.of(ready));
    }

    @AfterEach
    void leaveCompany() {
        TenantContext.clear();
    }

    @Test
    void aReadyRequirementBecomesATaskForTheLeadLinkedToItWhenTheRuleAllows() {
        when(rules.decide("alice", "p1", ConfirmType.TASK_PARAMS, "requirement", "builtin:7", Map.of("openParams", 0)))
                .thenReturn(new ProxyConfirmGate.Decision(true, "按规则建", "rec-1"));
        TaskDto dto = mock(TaskDto.class);
        when(dto.id()).thenReturn("t77");
        when(tasks.create(any(CreateTaskRequest.class), eq("alice"), eq("lead-1"))).thenReturn(dto);

        planner.tick(now);

        ArgumentCaptor<CreateTaskRequest> req = ArgumentCaptor.forClass(CreateTaskRequest.class);
        verify(tasks).create(req.capture(), eq("alice"), eq("lead-1"));
        assertThat(req.getValue().title()).isEqualTo("做登录页");
        assertThat(req.getValue().brief()).isEqualTo("支持手机号登录");
        assertThat(req.getValue().requirement()).isEqualTo("7");
        assertThat(req.getValue().requirementScope()).isEqualTo("p1");
        ArgumentCaptor<AdvancementRun> run = ArgumentCaptor.forClass(AdvancementRun.class);
        verify(runs).log(run.capture());
        assertThat(run.getValue().action()).isEqualTo(AdvanceAction.SPLIT);
        assertThat(run.getValue().detail()).isEqualTo("t77");
        verify(notices, never()).save(any());
    }

    @Test
    void withoutTheRuleTheOwnerIsNudgedOnceADayAndNothingIsCreated() {
        when(rules.decide("alice", "p1", ConfirmType.TASK_PARAMS, "requirement", "builtin:7", Map.of("openParams", 0)))
                .thenReturn(ProxyConfirmGate.Decision.refer(null));
        when(notices.findByKey(eq("alice"), any())).thenReturn(Optional.empty());

        planner.tick(now);

        verify(tasks, never()).create(any(), any(), any());
        verify(runs, never()).log(any());
        ArgumentCaptor<Notice> saved = ArgumentCaptor.forClass(Notice.class);
        verify(notices).save(saved.capture());
        assertThat(saved.getValue().title()).contains("#7", "做登录页");
        assertThat(saved.getValue().body()).contains("项目甲");
    }

    @Test
    void nothingHappensWithoutAReadyRequirementOrALeadAgent() {
        when(requirements.readyToPlan("p1")).thenReturn(List.of());
        planner.tick(now);
        verify(tasks, never()).create(any(), any(), any());

        RequirementPlanner fresh = new RequirementPlanner(projects, projectService, requirements, tasks, rules, runs, notices);
        when(requirements.readyToPlan("p1")).thenReturn(List.of(ready));
        when(projectService.leadOf("p1")).thenReturn(null);
        fresh.tick(now);
        verify(tasks, never()).create(any(), any(), any());
    }

    @Test
    void aReadyRequirementCanBeSplitIntoDependentTasks() {
        when(rules.decide("alice", "p1", ConfirmType.TASK_PARAMS, "requirement", "builtin:7", Map.of("openParams", 0)))
                .thenReturn(new ProxyConfirmGate.Decision(true, "按规则建", "rec-1"));
        TaskSplitPlanner splitter = mock(TaskSplitPlanner.class);
        when(splitter.plan(ready)).thenReturn(List.of(
                new TaskSplitPlanner.PlannedTask("写设计", "设计说明", List.of()),
                new TaskSplitPlanner.PlannedTask("实现", "按设计实现", List.of(0)),
                new TaskSplitPlanner.PlannedTask("验证", "验证实现", List.of(0, 1))));
        planner.setSplitter(splitter);
        TaskDto t1 = task("t1");
        TaskDto t2 = task("t2");
        TaskDto t3 = task("t3");
        when(tasks.create(any(CreateTaskRequest.class), eq("alice"), eq("lead-1"))).thenReturn(t1, t2, t3);

        planner.tick(now);

        ArgumentCaptor<CreateTaskRequest> req = ArgumentCaptor.forClass(CreateTaskRequest.class);
        verify(tasks, org.mockito.Mockito.times(3)).create(req.capture(), eq("alice"), eq("lead-1"));
        assertThat(req.getAllValues()).extracting(CreateTaskRequest::title).containsExactly("写设计", "实现", "验证");
        assertThat(req.getAllValues().get(0).after()).isEmpty();
        assertThat(req.getAllValues().get(1).after()).containsExactly("t1");
        assertThat(req.getAllValues().get(2).after()).containsExactly("t1", "t2");
        assertThat(req.getAllValues()).allSatisfy(r -> {
            assertThat(r.requirement()).isEqualTo("7");
            assertThat(r.requirementScope()).isEqualTo("p1");
        });
        ArgumentCaptor<AdvancementRun> run = ArgumentCaptor.forClass(AdvancementRun.class);
        verify(runs).log(run.capture());
        assertThat(run.getValue().action()).isEqualTo(AdvanceAction.SPLIT);
        assertThat(run.getValue().reason()).contains("3 个任务");
        assertThat(run.getValue().detail()).isEqualTo("t1,t2,t3");
    }

    @Test
    void whenTheSplitPlannerFindsNothingTheRequirementStaysOneTask() {
        when(rules.decide("alice", "p1", ConfirmType.TASK_PARAMS, "requirement", "builtin:7", Map.of("openParams", 0)))
                .thenReturn(new ProxyConfirmGate.Decision(true, "按规则建", "rec-1"));
        TaskSplitPlanner splitter = mock(TaskSplitPlanner.class);
        when(splitter.plan(ready)).thenThrow(new IllegalStateException("no model"));
        planner.setSplitter(splitter);
        TaskDto dto = task("t77");
        when(tasks.create(any(CreateTaskRequest.class), eq("alice"), eq("lead-1"))).thenReturn(dto);

        planner.tick(now);

        ArgumentCaptor<CreateTaskRequest> req = ArgumentCaptor.forClass(CreateTaskRequest.class);
        verify(tasks).create(req.capture(), eq("alice"), eq("lead-1"));
        assertThat(req.getValue().title()).isEqualTo("做登录页");
        assertThat(req.getValue().brief()).isEqualTo("支持手机号登录");
        assertThat(req.getValue().after()).isEmpty();
        verify(runs).log(any(AdvancementRun.class));
    }

    private static TaskDto task(String id) {
        TaskDto dto = mock(TaskDto.class);
        when(dto.id()).thenReturn(id);
        return dto;
    }
}
