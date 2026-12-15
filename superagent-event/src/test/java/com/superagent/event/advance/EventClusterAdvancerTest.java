package com.superagent.event.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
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

class EventClusterAdvancerTest {

    @Test
    void aClusterWaitingOnItsOwnerForHoursGetsANudge() {
        EventClusterStore clusters = mock(EventClusterStore.class);
        NoticeStore notices = mock(NoticeStore.class);
        Instant old = Instant.parse("2026-12-01T00:00:00Z");
        EventCluster c = new EventCluster("c1", "k1", EventCluster.USER, "ada", null, "客户催报价", "对方在等回复",
                EventCluster.State.WAITING_HUMAN, "m1", old, old, old);
        when(clusters.waitingHumanBefore(any(), anyInt())).thenReturn(List.of(c));
        when(notices.findByKey("ada", "cluster:c1")).thenReturn(Optional.empty());

        EventClusterAdvancer advancer = new EventClusterAdvancer(clusters, notices);
        List<AdvanceCandidate> waiting = advancer.waiting();

        assertThat(waiting).singleElement().satisfies(candidate -> {
            assertThat(candidate.type()).isEqualTo(WorkItemType.EVENT_CLUSTER);
            assertThat(candidate.kind()).isEqualTo(WaitKind.STALE);
            assertThat(candidate.refId()).isEqualTo("c1");
            assertThat(candidate.owner()).isEqualTo("ada");
            assertThat(candidate.reason()).contains("还在等你").contains("对方在等回复");
        });

        assertThat(advancer.remind(waiting.get(0), "这件事已经几个小时没有动静")).isTrue();
        verify(notices).save(argThat(n -> n.key().equals("cluster:c1") && n.kind() == Notice.Kind.CONFIRM
                && n.state() == Notice.State.OPEN && n.title().equals("客户催报价")));
    }
}
