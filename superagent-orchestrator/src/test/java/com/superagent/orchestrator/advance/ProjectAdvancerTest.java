package com.superagent.orchestrator.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.chat.AgentType;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectItemKind;
import com.superagent.core.project.ProjectItemStore;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.requirement.NeedsYou;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.requirement.RequirementOrigin;
import com.superagent.core.requirement.RequirementPriority;
import com.superagent.core.requirement.RequirementSource;
import com.superagent.core.requirement.RequirementStatus;
import com.superagent.core.requirement.RequirementStore;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskSource;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The project SuperAgent's first version: one daily report per project on its owner's to-do page. */
class ProjectAdvancerTest {

    private final ProjectStore projects = mock(ProjectStore.class);
    private final ProjectItemStore items = mock(ProjectItemStore.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final RequirementStore requirements = mock(RequirementStore.class);
    private final NoticeStore notices = mock(NoticeStore.class);
    private final ProjectAdvancer advancer = new ProjectAdvancer(projects, items, tasks, requirements, notices);
    private final Instant now = Instant.now();

    private Project project(String id, String name, String owner, ProjectStatus status) {
        return new Project(id, name, null, owner, status, now, now, status == ProjectStatus.ARCHIVED ? now : null);
    }

    @Test
    void aProjectWithWaitingWorkBecomesOneDailyReportForItsOwner() {
        when(projects.list()).thenReturn(List.of(project("p1", "看板", "alice", ProjectStatus.ACTIVE),
                project("p2", "旧项目", "bob", ProjectStatus.ARCHIVED)));
        Requirement r = new Requirement("r1", "p1", RequirementSource.BUILTIN, "3", "分页统一 100", null, null,
                RequirementStatus.TODO, NeedsYou.APPROVE, null, RequirementPriority.NORMAL, false,
                RequirementOrigin.MANUAL, "alice", "alice", null, List.of(), now, now);
        when(requirements.needingYou(200)).thenReturn(List.of(r));
        Task t = new Task("t1", "接口联调", null, TaskSource.TASK_FORM, null, null, "general", TaskStatus.ERROR,
                40, BigDecimal.ZERO, null, AgentType.CLAUDE, null, "alice", "boom", now, now, null, now);
        when(tasks.listTasks()).thenReturn(List.of(t));
        when(items.projectsOfKind(ProjectItemKind.TASK)).thenReturn(Map.of("t1", "p1"));

        var candidates = advancer.waiting();
        assertThat(candidates).singleElement().satisfies(c -> {
            assertThat(c.type()).isEqualTo(WorkItemType.PROJECT);
            assertThat(c.refId()).isEqualTo("p1");
            assertThat(c.owner()).isEqualTo("alice");
            assertThat(c.kind()).isEqualTo(WaitKind.APPROVAL);
            assertThat(c.waitKey()).startsWith("project:p1:");
            assertThat(c.reason()).contains("1 条需求", "分页统一 100", "等你批准", "1 个任务", "接口联调", "失败");
        });
    }

    @Test
    void anEmptyOrArchivedProjectIsNotReported() {
        when(projects.list()).thenReturn(List.of(project("p1", "空的", "alice", ProjectStatus.ACTIVE),
                project("p2", "归档", "bob", ProjectStatus.ARCHIVED)));
        when(requirements.needingYou(200)).thenReturn(List.of());
        when(items.projectsOfKind(ProjectItemKind.TASK)).thenReturn(Map.of());
        when(tasks.listTasks()).thenReturn(List.of());

        assertThat(advancer.waiting()).isEmpty();
    }

    @Test
    void theReportIsOneReopenedItemOnTheOwnersToDoPage() {
        var candidate = new AdvanceCandidate(WorkItemType.PROJECT, "p1", "alice", "p1", "项目「看板」",
                WaitKind.APPROVAL, "project:p1:1", "两件事在等你");
        when(notices.findByKey("alice", "project:p1")).thenReturn(Optional.empty());

        assertThat(advancer.remind(candidate, "两件事在等你")).isTrue();
        ArgumentCaptor<Notice> saved = ArgumentCaptor.forClass(Notice.class);
        verify(notices).save(saved.capture());
        assertThat(saved.getValue()).satisfies(n -> {
            assertThat(n.owner()).isEqualTo("alice");
            assertThat(n.key()).isEqualTo("project:p1");
            assertThat(n.kind()).isEqualTo(Notice.Kind.CONFIRM);
            assertThat(n.state()).isEqualTo(Notice.State.OPEN);
            assertThat(n.linkType()).isEqualTo("project");
            assertThat(n.linkId()).isEqualTo("p1");
            assertThat(n.body()).isEqualTo("两件事在等你");
        });

        // Next day's report reopens the same item instead of piling another one up.
        Notice existing = saved.getValue();
        when(notices.findByKey("alice", "project:p1")).thenReturn(Optional.of(existing.withState(Notice.State.DONE)));
        advancer.remind(candidate, "还是这两件事");
        verify(notices, org.mockito.Mockito.times(2)).save(saved.capture());
        assertThat(saved.getValue().state()).isEqualTo(Notice.State.OPEN);
        assertThat(saved.getValue().body()).isEqualTo("还是这两件事");
    }
}
