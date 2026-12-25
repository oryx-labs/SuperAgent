package com.superagent.task;

import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.project.ProjectAccess;
import com.superagent.core.project.ProjectItemKind;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskLinkStore;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.permission.DefaultPolicy;
import com.superagent.permission.PermissionService;
import com.superagent.permission.ResourceType;
import com.superagent.permission.SubjectResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Tasks as permission resources (docs/superagent-permission.html §5.5): type {@code task}, actions {@code view}
 * (see it), {@code use} (reply, resume, run now, carry on from it) and {@code manage} (stop, delete, and what its
 * creator alone does: tags, subtasks, hold). The relation comes from the task's own data: its creator ({@code owner}),
 * or the project it was made in — its owner ({@code project_owner}), a member ({@code project_member}), or someone
 * who sees it through a department ({@code project_viewer}). The default is what tasks always allowed and is the
 * ceiling: rules or the company's permission system can only narrow it.
 */
@Configuration(proxyBeanMethods = false)
public class TaskPermissions {

    public static final String TYPE = "task";
    public static final String VIEW = "view";
    public static final String USE = "use";
    public static final String MANAGE = "manage";

    static final String OWNER = "owner";
    static final String PROJECT_OWNER = "project_owner";
    static final String PROJECT_MEMBER = "project_member";
    static final String PROJECT_VIEWER = "project_viewer";

    private final TaskStore tasks;
    // Lazy: projects, links and the engine reach back to services that themselves read tasks.
    private Supplier<TaskLinkStore> links = () -> null;
    private Supplier<ProjectAccess> projects = () -> null;
    private Supplier<PermissionService> permissions = () -> null;
    private Supplier<SubjectResolver> subjects = () -> null;

    public TaskPermissions(TaskStore tasks) {
        this.tasks = tasks;
    }

    @Autowired
    void wire(ObjectProvider<TaskLinkStore> links, ObjectProvider<ProjectAccess> projects,
              ObjectProvider<PermissionService> permissions, ObjectProvider<SubjectResolver> subjects) {
        Supplier<TaskLinkStore> l = links::getIfAvailable;
        Supplier<ProjectAccess> p = projects::getIfAvailable;
        use(l, p, permissions::getIfAvailable, subjects::getIfAvailable);
    }

    /** Without Spring (tests, and the service's own wiring). */
    public void use(Supplier<TaskLinkStore> links, Supplier<ProjectAccess> projects) {
        this.links = links;
        this.projects = projects;
    }

    public void useProjects(ProjectAccess projects) {
        this.projects = () -> projects;
    }

    public void useLinks(TaskLinkStore links) {
        this.links = () -> links;
    }

    void useEngine(PermissionService permissions, SubjectResolver subjects) {
        use(links, projects, () -> permissions, () -> subjects);
    }

    private void use(Supplier<TaskLinkStore> links, Supplier<ProjectAccess> projects,
                     Supplier<PermissionService> permissions, Supplier<SubjectResolver> subjects) {
        this.links = links;
        this.projects = projects;
        this.permissions = permissions;
        this.subjects = subjects;
    }

    @Bean
    ResourceType taskResourceType() {
        return new ResourceType(TYPE, Set.of(VIEW, USE, MANAGE),
                Set.of(OWNER, PROJECT_OWNER, PROJECT_MEMBER, PROJECT_VIEWER),
                (subject, resource) -> subject == null || resource.id() == null ? null
                        : tasks.findTask(resource.id()).filter(t -> t.status() != TaskStatus.DELETED)
                                .map(t -> relation(subject.userId(), t)).orElse(null),
                TaskPermissions::defaultPolicy, null);
    }

    /** The user's closest relation to the live task, or null (missing, deleted, or not theirs to see). */
    public String relation(String user, Task task) {
        if (user == null || task == null || task.status() == TaskStatus.DELETED) {
            return null;
        }
        if (user.equals(task.createdBy())) {
            return OWNER;
        }
        ProjectAccess p = projects.get();
        String project = p == null ? null : projectOf(p, task.id());
        if (project == null) {
            return null;
        }
        if (p.owns(project, user)) {
            return PROJECT_OWNER;
        }
        if (p.member(project, user)) {
            return PROJECT_MEMBER;
        }
        return p.visibleThroughProject(ProjectItemKind.TASK, task.id(), user) ? PROJECT_VIEWER : null;
    }

    /** A subtask belongs to its complex task's project. */
    private String projectOf(ProjectAccess p, String taskId) {
        TaskLinkStore l = links.get();
        String parent = l == null ? null : l.find(taskId).map(com.superagent.core.task.TaskLink::parentId).orElse(null);
        String top = parent != null ? parent : taskId;
        return p.projectOfTask(top).orElse(null);
    }

    /**
     * Whether {@code user} may {@code action} the task. What the relation allows by default is the ceiling; the
     * company's permissions (built-in rules or its own system) can only take away from it.
     */
    public boolean permits(String user, Task task, String action) {
        String relation = relation(user, task);
        if (relation == null || defaultPolicy(null, action, null, relation, Map.of()) != DefaultPolicy.Outcome.ALLOW) {
            return false;
        }
        PermissionService engine = permissions.get();
        SubjectResolver resolver = subjects.get();
        if (engine == null || resolver == null) {
            // Missing engine: denied unless the install explicitly says it has no permission module.
            return !com.superagent.permission.PermissionRequired.required();
        }
        Subject subject;
        try {
            subject = resolver.resolve(user);
        } catch (RuntimeException e) {
            return false; // without the person's roles and groups, a rule denying them couldn't apply
        }
        return engine.check(new PermissionRequest(subject, action, new ResourceRef(TYPE, task.id()))).allowed();
    }

    /** What tasks always allowed: the creator everything; the project's owner everything, a member view and use, a viewer view. */
    static DefaultPolicy.Outcome defaultPolicy(Subject subject, String action, ResourceRef resource, String relation,
                                               Map<String, Object> context) {
        return switch (relation == null ? "" : relation) {
            case OWNER, PROJECT_OWNER -> DefaultPolicy.Outcome.ALLOW;
            case PROJECT_MEMBER -> MANAGE.equals(action) ? DefaultPolicy.Outcome.DENY : DefaultPolicy.Outcome.ALLOW;
            case PROJECT_VIEWER -> VIEW.equals(action) ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY;
            default -> DefaultPolicy.Outcome.DENY;
        };
    }
}
