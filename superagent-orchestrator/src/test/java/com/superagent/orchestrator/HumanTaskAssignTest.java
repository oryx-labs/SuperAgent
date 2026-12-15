package com.superagent.orchestrator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.agent.AgentService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.api.task.TaskDto;
import com.superagent.core.agent.SuperAgentWorkStore;
import com.superagent.core.chat.AgentType;
import com.superagent.core.error.ConflictException;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.task.AssigneeType;
import com.superagent.core.task.MergeState;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskSource;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.project.ProjectService;
import com.superagent.runtime.mcp.McpGrants;
import com.superagent.task.TaskKinds;
import com.superagent.task.TaskService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The SuperAgent hands a task to a person in one of the user's projects: as the user (only a project's owner may
 * dispatch), made in that project, and with what the person says about it coming back to the tools.
 */
class HumanTaskAssignTest {

    private final TaskService taskService = mock(TaskService.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final ProjectService projects = mock(ProjectService.class);
    private final UserStore users = mock(UserStore.class);
    private final SuperAgentService service = new SuperAgentService(mock(AgentService.class), null, null, taskService,
            tasks, null, null, null, null, null, null, null, mock(SuperAgentWorkStore.class), mock(AgentLogService.class),
            null, List.of(), 0, 0, 6, "Asia/Shanghai");

    HumanTaskAssignTest() {
        service.setProjects(projects);
        service.setUsers(users);
    }

    @Test
    void aNewTaskIsMadeInTheProjectAndHandedToThePerson() {
        person("u2", "张三");
        project("p1", "对账项目");
        when(projects.owns("p1", "ada")).thenReturn(true);
        when(projects.member("p1", "u2")).thenReturn(true);
        when(projects.leadOf("p1")).thenReturn("lead");
        TaskDto made = mock(TaskDto.class);
        when(made.id()).thenReturn("t9");
        when(taskService.create(any(), eq("ada"), eq("lead"))).thenReturn(made);
        when(tasks.findTask("t9")).thenReturn(Optional.of(task("t9")));

        assertThat(service.assignHuman("ada", null, "对账项目", "对账", "核对 10 月的账", "张三"))
                .contains("张三").contains("t9");
        verify(taskService).assign("t9", "ada", AssigneeType.USER, "u2");
        verify(taskService, never()).delete(any(), any());
    }

    @Test
    void aTaskThatCannotBeHandedOverIsNotLeftBehind() {
        person("u2", "张三");
        project("p1", "对账项目");
        when(projects.owns("p1", "ada")).thenReturn(true);
        when(projects.member("p1", "u2")).thenReturn(true);
        when(projects.leadOf("p1")).thenReturn("lead");
        TaskDto made = mock(TaskDto.class);
        when(made.id()).thenReturn("t9");
        when(taskService.create(any(), eq("ada"), eq("lead"))).thenReturn(made);
        when(taskService.assign("t9", "ada", AssigneeType.USER, "u2"))
                .thenThrow(new ConflictException("任务已经开始，不能再改执行者"));

        assertThatThrownBy(() -> service.assignHuman("ada", null, "对账项目", "对账", "核对 10 月的账", "张三"))
                .isInstanceOf(ConflictException.class);
        verify(taskService).delete("t9", "ada");
    }

    @Test
    void onlyTheProjectsOwnerHandsWorkToItsMembers() {
        person("u2", "张三");
        project("p1", "对账项目");
        assertThatThrownBy(() -> service.assignHuman("ada", null, "p1", "对账", "核对", "张三"))
                .hasMessageContaining("项目负责人");
        verify(taskService, never()).create(any(), any(), any());

        when(projects.owns("p1", "ada")).thenReturn(true);
        assertThatThrownBy(() -> service.assignHuman("ada", null, "p1", "对账", "核对", "张三"))
                .hasMessageContaining("不在这个项目里");
        verify(taskService, never()).create(any(), any(), any());
    }

    @Test
    void anExistingTaskIsHandedOverAsItIs() {
        person("u2", "张三");
        when(tasks.findTask("t9")).thenReturn(Optional.of(task("t9")));

        assertThat(service.assignHuman("ada", "t9", null, null, null, "张三")).contains("t9");
        verify(taskService).assign("t9", "ada", AssigneeType.USER, "u2");
        verify(taskService, never()).create(any(), any(), any());
    }

    @Test
    void theToolIsTheChatsAloneAndWhatThePersonSaidComesBack() throws Exception {
        SuperAgentService mocked = mock(SuperAgentService.class);
        when(mocked.assignHuman("ada", null, "对账项目", "对账", "核对 10 月的账", "张三")).thenReturn("已派给 张三（任务 t9）");
        var chat = new McpGrants.Grant("tk", McpGrants.Kind.SUPER, "ada", null, "sa", "s", "m", null);
        var json = new ObjectMapper();
        var args = json.readTree("{\"project\":\"对账项目\",\"title\":\"对账\",\"brief\":\"核对 10 月的账\",\"person\":\"张三\"}");
        SuperAgentTools tools = new SuperAgentTools(mocked, null, TaskKinds.core());
        assertThat(tools.call(chat, "assign_human_task", args).text()).contains("t9");
        assertThat(SuperAgentService.CHAT_TOOLS).contains("mcp__superagent__assign_human_task");
        assertThat(SuperAgentService.EXTERNAL_ROUND_TOOLS).doesNotContain("mcp__superagent__assign_human_task");

        TaskDto rejected = mock(TaskDto.class);
        when(rejected.title()).thenReturn("对账");
        when(rejected.status()).thenReturn("pending");
        when(rejected.assigneeType()).thenReturn("user");
        when(rejected.assigneeUserId()).thenReturn("u2");
        when(rejected.humanState()).thenReturn("rejected");
        when(rejected.error()).thenReturn("这周不在我范围");
        when(rejected.mergeState()).thenReturn("none");
        when(mocked.taskView("ada", "t9")).thenReturn(rejected);
        when(mocked.personName("u2")).thenReturn("张三");
        assertThat(tools.call(chat, "get_task", json.readTree("{\"id\":\"t9\"}")).text())
                .contains("张三").contains("拒绝了").contains("这周不在我范围");
    }

    private void person(String id, String name) {
        User u = new User(id, id, name, Set.of(), true, null, null, null, UserSource.LOCAL, Instant.now(), Instant.now());
        Mockito.when(users.listUsers()).thenReturn(List.of(u));
        Mockito.when(users.findById(id)).thenReturn(Optional.of(u));
    }

    private void project(String id, String name) {
        Project p = new Project(id, name, null, "ada", ProjectStatus.ACTIVE, Instant.now(), Instant.now(), null);
        Mockito.when(projects.projectsOf("ada")).thenReturn(List.of(p));
    }

    private static Task task(String id) {
        Instant now = Instant.now();
        return new Task(id, "对账", "核对 10 月的账", TaskSource.WEB_CHAT, null, null, "general", TaskStatus.PENDING, 0,
                BigDecimal.ZERO, null, AgentType.CLAUDE, null, "ada", null, now, null, null, now, null,
                AssigneeType.AGENT, null, null, MergeState.NONE, null, null, null, null);
    }
}
