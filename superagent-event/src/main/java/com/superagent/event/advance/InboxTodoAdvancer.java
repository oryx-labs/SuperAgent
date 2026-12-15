package com.superagent.event.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItemAdvancer;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.inbox.InboxTodo;
import com.superagent.core.inbox.InboxTodoStore;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * A to-do untouched for a day gets one nudge a day on the owner's to-do page. It does not complete it or turn it into
 * a task: those change what the person owns, so this first version only reminds.
 */
@Component
public class InboxTodoAdvancer implements WorkItemAdvancer {

    static final Duration STALE = Duration.ofHours(24);
    private static final int LIMIT = 50;

    private final InboxTodoStore todos;
    private final NoticeStore notices;

    public InboxTodoAdvancer(InboxTodoStore todos, NoticeStore notices) {
        this.todos = todos;
        this.notices = notices;
    }

    @Override
    public WorkItemType type() {
        return WorkItemType.TODO;
    }

    @Override
    public List<AdvanceCandidate> waiting() {
        Instant now = Instant.now();
        String day = String.valueOf(now.getEpochSecond() / 86_400);
        return todos.openBefore(now.minus(STALE), LIMIT).stream()
                .filter(t -> t.owner() != null && !t.owner().isBlank())
                .map(t -> new AdvanceCandidate(type(), t.id(), t.owner(), null, t.title(), WaitKind.DUE,
                        "todo:" + t.id() + ":" + day, why(t)))
                .toList();
    }

    private static String why(InboxTodo t) {
        return "这项待办已经一天多没有动过" + (t.due() == null || t.due().isBlank() ? "" : "（截止：" + t.due() + "）");
    }

    @Override
    public boolean remind(AdvanceCandidate item, String reason) {
        Notice existing = notices.findByKey(item.owner(), "todo:" + item.refId()).orElse(null);
        if (existing == null) {
            return false; // done, dismissed or handed to an agent: nothing left to nudge
        }
        // Keep the original detail, replace yesterday's reminder instead of stacking one per day.
        String base = existing.body() == null ? "" : existing.body().split("\nSuperAgent：")[0].stripTrailing();
        String body = (base.isBlank() ? "" : base + "\n") + "SuperAgent：" + reason;
        notices.save(existing.with(Notice.Kind.ACTION, Notice.State.OPEN, existing.title(), body, existing.actor()));
        return true;
    }
}
