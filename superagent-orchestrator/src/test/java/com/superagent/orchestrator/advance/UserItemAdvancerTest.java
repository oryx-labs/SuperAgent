package com.superagent.orchestrator.advance;

import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItem;
import com.superagent.core.advancement.WorkItemAdvancer;
import com.superagent.core.advancement.WorkItemType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class UserItemAdvancerTest {

    private final TaskAdvancerTest.MemoryStore store = new TaskAdvancerTest.MemoryStore();
    private final Instant now = Instant.parse("2026-12-03T10:00:00Z");

    @Test
    void nudgesOncePerWaitAndRecordsIt() {
        AtomicReference<String> wait = new AtomicReference<>("day-1");
        AtomicInteger sent = new AtomicInteger();
        WorkItemAdvancer todos = new WorkItemAdvancer() {
            public WorkItemType type() { return WorkItemType.TODO; }
            public List<AdvanceCandidate> waiting() {
                return List.of(new AdvanceCandidate(WorkItemType.TODO, "t1", "ada", null, "Send the report",
                        WaitKind.DUE, wait.get(), "due yesterday"));
            }
            public boolean remind(AdvanceCandidate item, String reason) {
                sent.incrementAndGet();
                return true;
            }
        };
        UserItemAdvancer advancer = new UserItemAdvancer(List.of(todos), store, 5);

        advancer.tick(now);
        assertThat(sent.get()).isEqualTo(1);
        assertThat(store.items.get("t1").state()).isEqualTo(WorkItem.HANDLED);
        assertThat(store.actions()).containsExactly(AdvanceAction.REMIND);

        advancer.tick(now.plusSeconds(60)); // the same wait is not nudged again
        assertThat(sent.get()).isEqualTo(1);

        wait.set("day-2"); // a new day is a new thing to say
        advancer.tick(now.plusSeconds(120));
        assertThat(sent.get()).isEqualTo(2);
        assertThat(store.actions()).containsExactly(AdvanceAction.REMIND, AdvanceAction.REMIND);
    }

    @Test
    void aProviderThatHasNothingToSendLeavesTheItemOpen() {
        WorkItemAdvancer cluster = new WorkItemAdvancer() {
            public WorkItemType type() { return WorkItemType.EVENT_CLUSTER; }
            public List<AdvanceCandidate> waiting() {
                return List.of(new AdvanceCandidate(WorkItemType.EVENT_CLUSTER, "c1", "ada", null, "Waiting",
                        WaitKind.STALE, "day-1", "still waiting"));
            }
            public boolean remind(AdvanceCandidate item, String reason) { return false; }
        };
        UserItemAdvancer advancer = new UserItemAdvancer(List.of(cluster), store, 5);

        advancer.tick(now);
        assertThat(store.items.get("c1").state()).isEqualTo(WorkItem.OPEN); // nothing was sent, nothing recorded
        assertThat(store.actions()).isEmpty();

        advancer.tick(now.plusSeconds(60)); // still open, so a later pass may try again
        assertThat(store.actions()).isEmpty();
    }
}
