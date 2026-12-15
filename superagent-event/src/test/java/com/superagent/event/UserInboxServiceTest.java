package com.superagent.event;

import com.superagent.api.inbox.InboxEventDto;
import com.superagent.api.inbox.InboxTodoDto;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import com.superagent.core.inbox.InboxTodo;
import com.superagent.core.inbox.InboxTodoStore;
import com.superagent.platform.integration.IntegrationService;
import com.superagent.task.TaskService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Acting on one message from the digest: make it a to-do, or file it away. */
class UserInboxServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-05T02:00:00Z");

    private final Map<String, InboxEvent> events = new LinkedHashMap<>();
    private final List<InboxTodo> todos = new ArrayList<>();

    private final InboxEventStore eventStore = new InboxEventStore() {
        @Override public boolean insertIfAbsent(InboxEvent e) { events.put(e.id(), e); return true; }
        @Override public void update(InboxEvent e) { events.put(e.id(), e); }
        @Override public List<InboxEvent> pending(String owner, EventPriority p, int limit) { return List.of(); }
        @Override public List<InboxEvent> recent(String owner, int limit) {
            return events.values().stream().filter(e -> e.owner().equals(owner)).limit(limit).toList();
        }
        @Override public List<InboxEvent> deliverable(String owner, Instant a, String id, int limit) { return List.of(); }
        @Override public List<InboxEvent> deliverableProject(String p, Instant a, String id, int limit) { return List.of(); }
        @Override public List<InboxEvent> export(Instant f, Instant t, String o, int limit) { return List.of(); }
        @Override public Optional<InboxEvent> findEvent(String id) { return Optional.ofNullable(events.get(id)); }
        @Override public List<InboxEvent> findByExternal(String s, String id) { return List.of(); }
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

    private final UserInboxService inbox = new UserInboxService(mock(EventSourceStore.class),
            mock(IntegrationService.class), eventStore, todoStore, mock(TaskService.class),
            event -> { });

    private void given(String id, String owner, String text) {
        events.put(id, new InboxEvent(id, owner, EventSource.FEISHU, "x" + id, "c1", "项目群", "group", null,
                "u1", "老板", text, true, null, EventPriority.P1, "理由", false, null, NOW, NOW, NOW, "text", null,
                "user", null, null, null, null, null));
    }

    @Test
    void aDigestItemBecomesATodoThatPointsAtTheMessage() {
        given("m1", "ada", "请尽快出报价单");

        InboxTodoDto todo = inbox.eventToTodo("ada", "m1", null);

        assertThat(todo.title()).startsWith("回复：");
        assertThat(todo.title()).contains("报价单");
        assertThat(todos.get(0).eventIds()).isEqualTo("m1");
        assertThat(events.get("m1").handling()).isEqualTo("todo");
    }

    @Test
    void aDigestItemCanBeFiledAway() {
        given("m2", "ada", "促销活动");

        InboxEventDto dto = inbox.ignoreEvent("ada", "m2");

        assertThat(dto.handling()).isEqualTo("ignored");
        assertThat(events.get("m2").handling()).isEqualTo("ignored");
    }

    @Test
    void anotherPersonsMessageIsNotFound() {
        given("m3", "ada", "请尽快回复");

        assertThatThrownBy(() -> inbox.ignoreEvent("bob", "m3"))
                .isInstanceOf(com.superagent.core.error.NotFoundException.class);
    }
}
