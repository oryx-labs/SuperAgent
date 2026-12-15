package com.superagent.platform.notice;

import com.superagent.core.chat.AgentType;
import com.superagent.core.notice.NoticeEvents;
import com.superagent.core.task.AssigneeType;
import com.superagent.core.task.HumanTaskState;
import com.superagent.core.task.MergeState;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskSource;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.platform.tenant.CompanyService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

/** What the task rows say about work handed to people reaches the to-do page as events; nothing else does. */
class HumanTaskNoticeFeedTest {

    private final TaskStore tasks = Mockito.mock(TaskStore.class);
    private final CompanyService companies = Mockito.mock(CompanyService.class);
    private final List<Object> published = new ArrayList<>();
    private final HumanTaskNoticeFeed feed = new HumanTaskNoticeFeed(companies, tasks, published::add, 30);

    HumanTaskNoticeFeedTest() {
        Mockito.doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(companies).forEach(any());
    }

    @Test
    void aTaskHandedToAPersonAndADeliveryWaitingToBeMergedBecomeEvents() {
        Mockito.when(tasks.listTasks()).thenReturn(List.of(
                task("t1", AssigneeType.USER, "bob", HumanTaskState.ASSIGNED, MergeState.NONE, null, null, Instant.now()),
                task("t2", AssigneeType.AGENT, null, null, MergeState.PENDING, "dev-14", null, Instant.now()),
                task("t3", AssigneeType.AGENT, null, null, MergeState.NONE, null, null, Instant.now())));
        feed.check();
        assertThat(published).containsExactly(
                new NoticeEvents.HumanTaskChanged("t1", "ada", "对账", "bob", "assigned", null),
                new NoticeEvents.TaskMergeWaiting("t2", "ada", "对账", "dev-14"));
    }

    @Test
    void aRefusalOrABlockCarriesWhatThePersonSaid() {
        Mockito.when(tasks.listTasks()).thenReturn(List.of(
                task("t1", AssigneeType.USER, "bob", HumanTaskState.REJECTED, MergeState.NONE, null,
                        "这周不在我范围", Instant.now()),
                task("t2", AssigneeType.USER, "bob", HumanTaskState.BLOCKED, MergeState.NONE, null,
                        "等权限", Instant.now())));
        feed.check();
        assertThat(published).containsExactly(
                new NoticeEvents.HumanTaskChanged("t1", "ada", "对账", "bob", "rejected", "这周不在我范围"),
                new NoticeEvents.HumanTaskChanged("t2", "ada", "对账", "bob", "blocked", "等权限"));
    }

    @Test
    void whatSettledLongAgoIsLeftAlone() {
        Mockito.when(tasks.listTasks()).thenReturn(List.of(
                task("t1", AssigneeType.USER, "bob", HumanTaskState.REJECTED, MergeState.NONE, null, "不做",
                        Instant.now().minus(Duration.ofDays(30)))));
        feed.check();
        assertThat(published).isEmpty();
    }

    private static Task task(String id, AssigneeType assignee, String userId, HumanTaskState human, MergeState merge,
                             String branch, String error, Instant updatedAt) {
        return new Task(id, "对账", "核对 10 月的账", TaskSource.WEB_CHAT, null, branch, "general", TaskStatus.PENDING, 0,
                BigDecimal.ZERO, null, AgentType.CLAUDE, null, "ada", error, updatedAt, null, null, updatedAt, null,
                assignee, userId, human, merge, merge == MergeState.PENDING ? updatedAt : null, null, null, null);
    }
}
