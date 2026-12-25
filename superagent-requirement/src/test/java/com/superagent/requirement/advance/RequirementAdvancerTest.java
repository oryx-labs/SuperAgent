package com.superagent.requirement.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import com.superagent.core.requirement.NeedsYou;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.requirement.RequirementOrigin;
import com.superagent.core.requirement.RequirementPriority;
import com.superagent.core.requirement.RequirementSource;
import com.superagent.core.requirement.RequirementStatus;
import com.superagent.core.requirement.RequirementStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RequirementAdvancerTest {

    private static final Instant OLD = Instant.parse("2026-12-01T00:00:00Z");

    private static Requirement requirement(NeedsYou needs) {
        return new Requirement("id1", "p1", RequirementSource.BUILTIN, "12", "Export CSV", "按月导出", null,
                RequirementStatus.TODO, needs, "agent proposed", RequirementPriority.NORMAL, false,
                RequirementOrigin.PROPOSAL, "ada", "bob", null, List.of(), OLD, OLD);
    }

    @Test
    void aRequirementWaitingForApprovalGetsANudgeOnItsOwnNotice() {
        RequirementStore requirements = mock(RequirementStore.class);
        NoticeStore notices = mock(NoticeStore.class);
        when(requirements.needingYou(50)).thenReturn(List.of(requirement(NeedsYou.APPROVE)));
        when(notices.findByKey("ada", "requirement:p1:12")).thenReturn(Optional.empty());

        RequirementAdvancer advancer = new RequirementAdvancer(requirements, notices);
        List<AdvanceCandidate> waiting = advancer.waiting();

        assertThat(waiting).singleElement().satisfies(c -> {
            assertThat(c.type()).isEqualTo(WorkItemType.REQUIREMENT);
            assertThat(c.kind()).isEqualTo(WaitKind.APPROVAL);
            assertThat(c.refId()).isEqualTo("p1|12");
            assertThat(c.owner()).isEqualTo("ada");
            assertThat(c.title()).isEqualTo("#12 Export CSV");
            assertThat(c.reason()).contains("等你批准").contains("agent proposed");
        });

        assertThat(advancer.remind(waiting.get(0), "需求 #12 等你批准")).isTrue();
        verify(notices).save(argThat(n -> n.key().equals("requirement:p1:12") && n.kind() == Notice.Kind.CONFIRM
                && n.state() == Notice.State.OPEN && n.body().contains("等你批准")));
    }

    @Test
    void aStuckRequirementReadsAsABlocker() {
        RequirementStore requirements = mock(RequirementStore.class);
        NoticeStore notices = mock(NoticeStore.class);
        when(requirements.needingYou(50)).thenReturn(List.of(requirement(NeedsYou.STUCK)));

        List<AdvanceCandidate> waiting = new RequirementAdvancer(requirements, notices).waiting();

        assertThat(waiting).singleElement().satisfies(c -> {
            assertThat(c.kind()).isEqualTo(WaitKind.BLOCKED);
            assertThat(c.reason()).contains("反复失败");
        });
    }

    @Test
    void aParentIsRemindedOnceWithItsPendingChildren() {
        RequirementStore requirements = mock(RequirementStore.class);
        NoticeStore notices = mock(NoticeStore.class);
        Requirement parent = new Requirement("id10", "p1", RequirementSource.BUILTIN, "10", "报表重做", null, null,
                RequirementStatus.TODO, null, null, RequirementPriority.NORMAL, true,
                RequirementOrigin.MANUAL, "bob", "ada", null, List.of(), OLD, OLD);
        Requirement child = new Requirement("id11", "p1", RequirementSource.BUILTIN, "11", "子任务", null, null,
                RequirementStatus.TODO, NeedsYou.STUCK, "任务失败三次", RequirementPriority.NORMAL, true,
                RequirementOrigin.MANUAL, "ada", "ada", null, List.of(), OLD, OLD, 0, "10");
        when(requirements.needingYou(50)).thenReturn(List.of(child));
        when(requirements.list("p1")).thenReturn(List.of(parent, child));

        List<AdvanceCandidate> waiting = new RequirementAdvancer(requirements, notices).waiting();

        assertThat(waiting).singleElement().satisfies(c -> {
            assertThat(c.refId()).isEqualTo("p1|10");
            assertThat(c.owner()).isEqualTo("bob");
            assertThat(c.title()).isEqualTo("#10 报表重做");
            assertThat(c.kind()).isEqualTo(WaitKind.BLOCKED);
            assertThat(c.reason()).contains("有 1 个子需求需要你").contains("#11「子任务」").contains("任务失败三次");
        });
    }
}
