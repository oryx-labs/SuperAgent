package com.superagent.event.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.inbox.InboxTodo;
import com.superagent.core.inbox.InboxTodoStore;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InboxTodoAdvancerTest {

    @Test
    void anOpenTodoSittingForADayIsNudgedOnItsOwnNotice() {
        InboxTodoStore todos = mock(InboxTodoStore.class);
        NoticeStore notices = mock(NoticeStore.class);
        Instant old = Instant.parse("2026-12-01T00:00:00Z");
        InboxTodo todo = new InboxTodo("t1", "ada", "Send the report", "Q3 numbers", "Bo", "2026-12-14", null,
                "飞书", InboxTodo.TodoStatus.OPEN, null, old, old);
        when(todos.openBefore(any(), anyInt())).thenReturn(List.of(todo));
        Notice existing = new Notice("n1", "ada", "todo:t1", Notice.Kind.ACTION, Notice.State.OPEN,
                "Send the report", "Q3 numbers", "飞书", "todo", "t1", old, old);
        when(notices.findByKey("ada", "todo:t1")).thenReturn(Optional.of(existing));

        InboxTodoAdvancer advancer = new InboxTodoAdvancer(todos, notices);
        List<AdvanceCandidate> waiting = advancer.waiting();

        assertThat(waiting).singleElement().satisfies(c -> {
            assertThat(c.type()).isEqualTo(WorkItemType.TODO);
            assertThat(c.kind()).isEqualTo(WaitKind.DUE);
            assertThat(c.owner()).isEqualTo("ada");
            assertThat(c.waitKey()).startsWith("todo:t1:");
            assertThat(c.reason()).contains("一天多没有动过").contains("2026-12-14");
        });

        assertThat(advancer.remind(waiting.get(0), "一天多没有动过")).isTrue();
        verify(notices).save(argThat(n -> n.kind() == Notice.Kind.ACTION && n.state() == Notice.State.OPEN
                && n.body().contains("SuperAgent：一天多没有动过") && n.body().contains("Q3 numbers")));
    }

    @Test
    void aTodoWithoutAnItemAnyMoreIsNotNudged() {
        InboxTodoStore todos = mock(InboxTodoStore.class);
        NoticeStore notices = mock(NoticeStore.class);
        when(todos.openBefore(any(), anyInt())).thenReturn(List.of(new InboxTodo("t2", "ada", "Old", null, null,
                null, null, null, InboxTodo.TodoStatus.OPEN, null, Instant.EPOCH, Instant.EPOCH)));
        when(notices.findByKey("ada", "todo:t2")).thenReturn(Optional.empty());

        InboxTodoAdvancer advancer = new InboxTodoAdvancer(todos, notices);
        assertThat(advancer.remind(advancer.waiting().get(0), "still open")).isFalse();
    }
}
