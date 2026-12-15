package com.superagent.event;

import com.superagent.api.inbox.InboxDigestDto;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import com.superagent.core.inbox.InboxTodo;
import com.superagent.core.inbox.InboxTodoStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The daily overview a person reads once: routine chatter by conversation, unhandled urgent items, open to-dos. */
class InboxDigestServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-05T02:00:00Z");

    private final List<InboxEvent> events = new ArrayList<>();
    private final List<InboxTodo> todos = new ArrayList<>();

    private final InboxEventStore eventStore = new InboxEventStore() {
        @Override public boolean insertIfAbsent(InboxEvent e) { return events.add(e); }
        @Override public List<InboxEvent> pending(String owner, EventPriority priority, int limit) {
            return events.stream().filter(e -> e.owner().equals(owner) && e.priority() == priority).limit(limit).toList();
        }
        @Override public List<InboxEvent> recent(String owner, int limit) {
            return events.stream().filter(e -> e.owner().equals(owner)).limit(limit).toList();
        }
        @Override public List<InboxEvent> recentForProject(String projectId, int limit) {
            return events.stream().filter(e -> projectId.equals(e.projectId())).limit(limit).toList();
        }
        @Override public List<InboxEvent> deliverable(String owner, Instant after, String afterId, int limit) {
            return List.of();
        }
        @Override public List<InboxEvent> deliverableProject(String projectId, Instant after, String afterId, int limit) {
            return List.of();
        }
        @Override public List<InboxEvent> export(Instant from, Instant to, String owner, int limit) {
            return List.of();
        }
        @Override public Optional<InboxEvent> findEvent(String id) {
            return events.stream().filter(e -> e.id().equals(id)).findFirst();
        }
        @Override public List<InboxEvent> findByExternal(String source, String externalId) { return List.of(); }
        @Override public void update(InboxEvent e) { }
        @Override public int deleteBefore(Instant at) { return 0; }
    };

    private final InboxTodoStore todoStore = new InboxTodoStore() {
        @Override public void save(InboxTodo todo) { todos.add(todo); }
        @Override public Optional<InboxTodo> find(String id) {
            return todos.stream().filter(t -> t.id().equals(id)).findFirst();
        }
        @Override public List<InboxTodo> list(String owner) {
            return todos.stream().filter(t -> t.owner().equals(owner)).toList();
        }
    };

    private final InboxDigestService digest = new InboxDigestService(eventStore, todoStore, () -> NOW);

    private InboxEvent event(String id, EventPriority priority, String chat, String text, String handling) {
        return new InboxEvent(id, "ada", EventSource.FEISHU, "x" + id, "c1", chat, "group", null, "u1", "老王",
                text, false, null, priority, "理由", handling != null, handling, NOW.minusSeconds(60),
                NOW.minusSeconds(60), NOW.minusSeconds(60), "text", null, "user", null, null, null, null, null);
    }

    @Test
    void routineMessagesAreGroupedByConversation() {
        events.add(event("1", EventPriority.P2, "项目群", "周会改到周五", null));
        events.add(event("2", EventPriority.P2, "项目群", "设计稿已上传", null));
        events.add(event("3", EventPriority.P2, null, "私聊的一句提醒", null));

        InboxDigestDto d = digest.compose("ada");

        assertThat(d.groups()).extracting(InboxDigestDto.Group::chat).containsExactly("项目群", "私聊");
        assertThat(d.groups().get(0).lines()).hasSize(2);
        assertThat(d.text()).contains("**项目群**").contains("周会改到周五");
    }

    @Test
    void unhandledUrgentMessagesAreListedAsMissed() {
        events.add(event("1", EventPriority.P0, "老板", "马上回我", null));
        events.add(event("2", EventPriority.P1, "同事", "看过方案了吗", "read"));

        InboxDigestDto d = digest.compose("ada");

        assertThat(d.missed()).extracting(InboxDigestDto.Missed::id).containsExactly("1");
        assertThat(d.text()).contains("还没处理的要紧消息").contains("马上回我");
    }

    @Test
    void openTodosAreSummarizedAndClosedOnesAreNot() {
        todos.add(new InboxTodo("t1", "ada", "交报价单", null, "老板", "周五", null, "项目群",
                InboxTodo.TodoStatus.OPEN, null, NOW, NOW));
        todos.add(new InboxTodo("t2", "ada", "已办的事", null, null, null, null, null,
                InboxTodo.TodoStatus.DONE, null, NOW, NOW));

        InboxDigestDto d = digest.compose("ada");

        assertThat(d.openTodos()).containsExactly("交报价单");
    }

    @Test
    void anEmptyDaySaysSoRatherThanReturningBlankText() {
        InboxDigestDto d = digest.compose("ada");

        assertThat(d.groups()).isEmpty();
        assertThat(d.text()).isEqualTo("今天没有需要汇总的消息。");
    }

    @Test
    void messagesOlderThanADayAreLeftOut() {
        events.add(new InboxEvent("old", "ada", EventSource.FEISHU, "x", "c1", "项目群", "group", null, "u1", "老王",
                "昨天的消息", false, null, EventPriority.P2, "理由", false, null, NOW.minusSeconds(90_000),
                NOW.minusSeconds(90_000), NOW.minusSeconds(90_000), "text", null, "user", null, null, null, null, null));

        assertThat(digest.compose("ada").groups()).isEmpty();
    }

    @Test
    void aProjectsDigestOnlyCarriesItsOwnMessagesAndNoPersonalTodos() {
        events.add(new InboxEvent("p1", "ada", EventSource.FEISHU, "x1", "c1", "项目群", "group", null, "u1", "老王",
                "项目里的进展", false, null, EventPriority.P2, "理由", false, null, NOW.minusSeconds(60),
                NOW.minusSeconds(60), NOW.minusSeconds(60), "text", null, "user", null, null, null, null, "proj-1"));
        events.add(event("2", EventPriority.P2, "别的群", "个人消息", null));
        todos.add(new InboxTodo("t1", "ada", "交报价单", null, null, null, null, null,
                InboxTodo.TodoStatus.OPEN, null, NOW, NOW));

        InboxDigestDto d = digest.composeProject("proj-1");

        assertThat(d.groups()).extracting(InboxDigestDto.Group::chat).containsExactly("项目群");
        assertThat(d.openTodos()).isEmpty();
    }

    @Test
    void aPersonalDigestKeepsProjectTrafficInItsOwnSection() {
        events.add(new InboxEvent("p1", "ada", EventSource.FEISHU, "x1", "c1", "项目群", "group", null, "u1", "老王",
                "项目里的进展", false, null, EventPriority.P2, "理由", false, null, NOW.minusSeconds(60),
                NOW.minusSeconds(60), NOW.minusSeconds(60), "text", null, "user", null, null, null, null, "proj-1"));
        events.add(event("2", EventPriority.P2, "私人会话", "个人消息", null));
        digest.setProjects(projectStore("proj-1", "阿尔法"));

        InboxDigestDto d = digest.compose("ada");

        assertThat(d.groups()).extracting(InboxDigestDto.Group::chat).containsExactly("私人会话");
        assertThat(d.projects()).extracting(InboxDigestDto.ProjectGroup::projectId).containsExactly("proj-1");
    }

    @Test
    void withoutAProjectStoreProjectTrafficIsNotExposed() {
        events.add(new InboxEvent("p1", "ada", EventSource.FEISHU, "x1", "c1", "项目群", "group", null, "u1", "老王",
                "项目里的进展", false, null, EventPriority.P2, "理由", false, null, NOW.minusSeconds(60),
                NOW.minusSeconds(60), NOW.minusSeconds(60), "text", null, "user", null, null, null, null, "proj-1"));

        InboxDigestDto d = digest.compose("ada");

        assertThat(d.projects()).isEmpty(); // membership can't be checked, so nothing is shown
    }

    @Test
    void aProjectTheOwnerIsNoLongerInIsLeftOut() {
        events.add(new InboxEvent("p1", "ada", EventSource.FEISHU, "x1", "c1", "项目群", "group", null, "u1", "老王",
                "项目里的进展", false, null, EventPriority.P2, "理由", false, null, NOW.minusSeconds(60),
                NOW.minusSeconds(60), NOW.minusSeconds(60), "text", null, "user", null, null, null, null, "proj-1"));
        digest.setProjects(projectStore("other-project", "别的项目"));

        assertThat(digest.compose("ada").projects()).isEmpty();
    }

    @Test
    void projectTrafficIsGroupedUnderTheProjectName() {
        events.add(new InboxEvent("p1", "ada", EventSource.FEISHU, "x1", "c1", "项目群", "group", null, "u1", "老王",
                "项目里的进展", false, null, EventPriority.P2, "理由", false, null, NOW.minusSeconds(60),
                NOW.minusSeconds(60), NOW.minusSeconds(60), "text", null, "user", null, null, null, null, "proj-1"));
        digest.setProjects(projectStore("proj-1", "阿尔法"));

        InboxDigestDto d = digest.compose("ada");

        assertThat(d.projects()).extracting(InboxDigestDto.ProjectGroup::name).containsExactly("阿尔法");
        assertThat(d.text()).contains("项目里的消息").contains("阿尔法");
    }

    private static com.superagent.core.project.ProjectStore projectStore(String id, String name) {
        var project = new com.superagent.core.project.Project(id, name, null, "ada",
                com.superagent.core.project.ProjectStatus.ACTIVE, NOW, NOW, null);
        return new com.superagent.core.project.ProjectStore() {
            @Override public void save(com.superagent.core.project.Project p) { }
            @Override public Optional<com.superagent.core.project.Project> find(String pid) {
                return id.equals(pid) ? Optional.of(project) : Optional.empty();
            }
            @Override public List<com.superagent.core.project.Project> list() { return List.of(project); }
            @Override public void saveMember(com.superagent.core.project.ProjectMember m) { }
            @Override public List<com.superagent.core.project.ProjectMember> members(String projectId) { return List.of(); }
            @Override public List<String> projectsOf(String username) { return List.of(id); }
        };
    }
}
