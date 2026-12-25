package com.superagent.orchestrator.advance;

import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.requirement.NeedsYou;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.requirement.RequirementOrigin;
import com.superagent.core.requirement.RequirementPriority;
import com.superagent.core.requirement.RequirementScopeProposal;
import com.superagent.core.requirement.RequirementScopeProposalStore;
import com.superagent.core.requirement.RequirementSource;
import com.superagent.core.requirement.RequirementStatus;
import com.superagent.core.requirement.RequirementStore;
import com.superagent.core.requirement.RequirementTrailStore;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.requirement.RequirementService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A stuck requirement is reviewed once: a drafted scope change waits for its owner, or "no change" is noted. */
class ScopeCoordinatorTest {

    private final ProjectStore projects = mock(ProjectStore.class);
    private final RequirementStore requirements = mock(RequirementStore.class);
    private final RequirementTrailStore trail = mock(RequirementTrailStore.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final RequirementScopeProposalStore proposals = mock(RequirementScopeProposalStore.class);
    private final RequirementService requirementService = mock(RequirementService.class);
    private final ScopeChangePlanner planner = mock(ScopeChangePlanner.class);
    private final AdvancementStore runs = mock(AdvancementStore.class);
    private final ScopeCoordinator coordinator =
            new ScopeCoordinator(projects, requirements, trail, tasks, proposals, requirementService, planner, runs);
    private final Instant now = Instant.parse("2026-12-22T10:00:00Z");

    private Requirement requirement(String key, NeedsYou needs, RequirementOrigin origin) {
        return new Requirement("r" + key, "p1", RequirementSource.BUILTIN, key, "给 API 加上限流",
                "## 目标\n所有接口都加上限流", null, RequirementStatus.DOING, needs, "任务失败", RequirementPriority.HIGH,
                true, origin, "alice", "alice", null, List.of(), now, now);
    }

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        when(projects.list()).thenReturn(List.of(
                new Project("p1", "项目甲", null, "alice", ProjectStatus.ACTIVE, now, now, null)));
        when(requirements.list("p1")).thenReturn(List.of(requirement("7", NeedsYou.STUCK, RequirementOrigin.MANUAL)));
        when(proposals.latest("p1", "builtin:7")).thenReturn(Optional.empty());
        when(trail.tasks("p1", "builtin:7")).thenReturn(List.of("t1"));
        Task failed = mock(Task.class);
        when(failed.status()).thenReturn(TaskStatus.ERROR);
        when(failed.title()).thenReturn("加上限流");
        when(failed.error()).thenReturn("改动范围过大");
        when(tasks.findTask("t1")).thenReturn(Optional.of(failed));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void aStuckRequirementGetsAScopeProposalForItsOwnerToDecide() {
        when(planner.draft(any(), anyList())).thenReturn(
                new ScopeChangePlanner.Draft(true, "先给读接口限流", "## 目标\n只给读接口加限流。", "范围太大"));

        coordinator.tick(now);

        ArgumentCaptor<List<String>> failures = ArgumentCaptor.forClass(List.class);
        verify(planner).draft(any(), failures.capture());
        assertThat(failures.getValue()).singleElement().asString().contains("加上限流", "改动范围过大");
        verify(requirementService).proposeScope("p1", "7", "alice", "system", "先给读接口限流",
                "## 目标\n只给读接口加限流。", "范围太大");
        ArgumentCaptor<AdvancementRun> run = ArgumentCaptor.forClass(AdvancementRun.class);
        verify(runs).log(run.capture());
        assertThat(run.getValue().action()).isEqualTo(AdvanceAction.CHANGE_SCOPE);
        assertThat(run.getValue().detail()).isEqualTo("先给读接口限流");
    }

    @Test
    void noChangeIsNotedAndAFailedReviewIsRetriedLater() {
        when(planner.draft(any(), anyList())).thenReturn(new ScopeChangePlanner.Draft(false, null, null, "权限问题"));
        coordinator.tick(now);
        verify(requirementService).noteScopeChecked("p1", "7", "system", "权限问题");
        verify(requirementService, never()).proposeScope(any(), any(), any(), any(), any(), any(), any());

        when(planner.draft(any(), anyList())).thenThrow(new IllegalStateException("down"));
        ScopeCoordinator fresh = new ScopeCoordinator(projects, requirements, trail, tasks, proposals,
                requirementService, planner, runs);
        fresh.tick(now);
        verify(requirementService, org.mockito.Mockito.times(1)).noteScopeChecked(any(), any(), any(), eq("权限问题"));
        verify(runs, never()).log(any());
    }

    @Test
    void reviewedOrNonStuckOrProposedRequirementsAreLeftAlone() {
        when(proposals.latest("p1", "builtin:7"))
                .thenReturn(Optional.of(new RequirementScopeProposal("p", "p1", "builtin:7", "旧", "旧", "原因",
                        RequirementScopeProposal.REJECTED, "system", now, now, "ada", null)));
        coordinator.tick(now);
        verify(planner, never()).draft(any(), anyList());

        when(proposals.latest("p1", "builtin:7")).thenReturn(Optional.empty());
        when(requirements.list("p1")).thenReturn(List.of(
                requirement("8", NeedsYou.CONFIRM_DONE, RequirementOrigin.MANUAL),
                requirement("9", NeedsYou.STUCK, RequirementOrigin.PROPOSAL)));
        ScopeCoordinator fresh = new ScopeCoordinator(projects, requirements, trail, tasks, proposals,
                requirementService, planner, runs);
        fresh.tick(now);
        verify(planner, never()).draft(any(), anyList());
    }
}
