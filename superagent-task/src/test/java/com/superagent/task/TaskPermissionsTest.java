package com.superagent.task;

import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.Subject;
import com.superagent.core.project.ProjectAccess;
import com.superagent.core.project.ProjectItemKind;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskLinkStore;
import com.superagent.core.task.TaskSource;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.permission.PermissionService;
import com.superagent.permission.ResourceTypeRegistry;
import com.superagent.permission.SubjectResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * t1 is ada's own; t2 was started by zoe in project p1 (ada owns it, bob is a member, cat sees it through a
 * department, carl is an outsider).
 */
class TaskPermissionsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final Map<String, Task> rows = new LinkedHashMap<>();
    private final Map<String, PermissionRule> rules = new LinkedHashMap<>();
    private PermissionService permissions;
    private TaskPermissions access;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        rows.put("t1", task("t1", "ada"));
        rows.put("t2", task("t2", "zoe"));
        TaskStore tasks = mock(TaskStore.class);
        when(tasks.findTask(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(i -> Optional.ofNullable(rows.get(i.getArgument(0))));
        TaskLinkStore links = mock(TaskLinkStore.class);
        when(links.find(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        ProjectAccess projects = mock(ProjectAccess.class);
        when(projects.projectOfTask("t2")).thenReturn(Optional.of("p1"));
        when(projects.owns("p1", "ada")).thenReturn(true);
        when(projects.member("p1", "bob")).thenReturn(true);
        when(projects.member("p1", "ada")).thenReturn(true);
        when(projects.visibleThroughProject(ProjectItemKind.TASK, "t2", "cat")).thenReturn(true);

        access = new TaskPermissions(tasks);
        access.use(() -> links, () -> projects);
        ResourceTypeRegistry types = new ResourceTypeRegistry();
        types.register(access.taskResourceType());
        permissions = new PermissionService(types, new PermissionRuleStore() {
            @Override public List<PermissionRule> list() { return List.copyOf(rules.values()); }
            @Override public Optional<PermissionRule> find(String id) { return Optional.ofNullable(rules.get(id)); }
            @Override public PermissionRule save(PermissionRule r) { rules.put(r.id(), r); return r; }
            @Override public void delete(String id) { rules.remove(id); }
        }, new PermissionProviderStore() {
            @Override public Optional<PermissionProviderConfig> find() { return Optional.empty(); }
            @Override public PermissionProviderConfig save(PermissionProviderConfig c) { return c; }
        });
        SubjectResolver subjects = mock(SubjectResolver.class);
        when(subjects.resolve("ada")).thenReturn(new Subject("ada", Set.of("USER"), Set.of()));
        when(subjects.resolve("bob")).thenReturn(new Subject("bob", Set.of("USER"), Set.of("d1")));
        when(subjects.resolve("cat")).thenReturn(new Subject("cat", Set.of("USER"), Set.of()));
        when(subjects.resolve("carl")).thenReturn(new Subject("carl", Set.of("USER"), Set.of()));
        access.useEngine(permissions, subjects);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static Task task(String id, String creator) {
        return new Task(id, id, null, TaskSource.TASK_FORM, null, null, null, TaskStatus.DONE, 100, null, null, null,
                null, creator, null, NOW, NOW, NOW, NOW);
    }

    private void rule(String id, String action, String taskId, String subjectType, String subjectId, String effect) {
        rules.put(id, new PermissionRule(id, "acme", TaskPermissions.TYPE, action, taskId, subjectType, subjectId,
                effect, "ada", NOW, NOW));
        permissions.invalidate("acme");
    }

    @Test
    void byDefaultTheCreatorManagesProjectPeopleViewAndUseAndNobodyElseSeesIt() {
        assertThat(access.relation("ada", rows.get("t1"))).isEqualTo(TaskPermissions.OWNER);
        assertThat(access.relation("bob", rows.get("t1"))).isNull();
        assertThat(access.relation("ada", rows.get("t2"))).isEqualTo(TaskPermissions.PROJECT_OWNER);
        assertThat(access.relation("bob", rows.get("t2"))).isEqualTo(TaskPermissions.PROJECT_MEMBER);
        assertThat(access.relation("cat", rows.get("t2"))).isEqualTo(TaskPermissions.PROJECT_VIEWER);

        for (String action : List.of(TaskPermissions.VIEW, TaskPermissions.USE, TaskPermissions.MANAGE)) {
            assertThat(access.permits("ada", rows.get("t1"), action)).isTrue();
            assertThat(access.permits("ada", rows.get("t2"), action)).isTrue(); // the project's owner
        }
        assertThat(access.permits("bob", rows.get("t2"), TaskPermissions.VIEW)).isTrue();
        assertThat(access.permits("bob", rows.get("t2"), TaskPermissions.USE)).isTrue();
        assertThat(access.permits("bob", rows.get("t2"), TaskPermissions.MANAGE)).isFalse();
        assertThat(access.permits("cat", rows.get("t2"), TaskPermissions.VIEW)).isTrue();
        assertThat(access.permits("cat", rows.get("t2"), TaskPermissions.USE)).isFalse();
        assertThat(access.permits("carl", rows.get("t2"), TaskPermissions.VIEW)).isFalse();
    }

    @Test
    void rulesOnlyNarrowWhatTheRelationAllows() {
        // Department d1 may no longer work the task: bob can still see it.
        rule("r1", TaskPermissions.USE, "t2", PermissionRule.SUBJECT_DEPARTMENT, "d1", PermissionRule.DENY);
        assertThat(access.permits("bob", rows.get("t2"), TaskPermissions.USE)).isFalse();
        assertThat(access.permits("bob", rows.get("t2"), TaskPermissions.VIEW)).isTrue();
        assertThat(access.permits("ada", rows.get("t2"), TaskPermissions.USE)).isTrue();

        // An allow can't hand carl the task, nor let a member delete it.
        rule("r2", "*", "*", PermissionRule.SUBJECT_ALL, null, PermissionRule.ALLOW);
        assertThat(access.permits("carl", rows.get("t2"), TaskPermissions.VIEW)).isFalse();
        assertThat(access.permits("bob", rows.get("t2"), TaskPermissions.MANAGE)).isFalse();

        // A rule can even keep the creator from viewing their own task.
        rule("r3", TaskPermissions.VIEW, "t1", PermissionRule.SUBJECT_USER, "ada", PermissionRule.DENY);
        assertThat(access.permits("ada", rows.get("t1"), TaskPermissions.VIEW)).isFalse();
        assertThat(access.permits("ada", rows.get("t1"), TaskPermissions.MANAGE)).isTrue();
    }
}
