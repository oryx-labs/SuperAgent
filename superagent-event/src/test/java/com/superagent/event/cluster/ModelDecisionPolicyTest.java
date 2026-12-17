package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** What the model's answer becomes: one action, a confidence, a reason — and nothing when it answers off-protocol. */
class ModelDecisionPolicyTest {

    @Test
    void aJsonAnswerBecomesADecision() {
        Optional<DecisionPolicy.Decision> decided = ModelDecisionPolicy.parse(
                "好的，判断如下：{\"action\":\"todo\",\"confidence\":0.82,\"reason\":\"甲方要方案\"}");

        assertThat(decided).isPresent();
        assertThat(decided.get().action()).isEqualTo(EventDecision.TODO);
        assertThat(decided.get().confidence()).isEqualTo(0.82);
        assertThat(decided.get().reason()).isEqualTo("甲方要方案");
        assertThat(decided.get().by()).isEqualTo(EventDecision.BY_MODEL);
    }

    @Test
    void aliasesAndOutOfRangeConfidenceAreHandled() {
        assertThat(ModelDecisionPolicy.parse("{\"action\":\"alert\",\"confidence\":7}"))
                .get().extracting(DecisionPolicy.Decision::action).isEqualTo(EventDecision.NOTIFY);
        assertThat(ModelDecisionPolicy.parse("{\"action\":\"drop\",\"confidence\":0.1}"))
                .get().extracting(DecisionPolicy.Decision::action).isEqualTo(EventDecision.IGNORE);
        assertThat(ModelDecisionPolicy.parse("{\"action\":\"whatever\",\"confidence\":0.9}")).isEmpty();
        assertThat(ModelDecisionPolicy.parse("没有 JSON")).isEmpty();
        assertThat(ModelDecisionPolicy.parse("")).isEmpty();
    }

    @Test
    void thePromptCarriesTheMessageAndSaysItIsData() {
        String prompt = ModelDecisionPolicy.prompt(cluster(), event());
        assertThat(prompt).contains("不可信").contains("打款").contains("甲方");
    }

    private static EventCluster cluster() {
        return EventCluster.open("k", EventCluster.USER, "u1", null, "打款", Instant.now());
    }

    private static InboxEvent event() {
        Instant now = Instant.now();
        return new InboxEvent("e1", "u1", "feishu", "x1", "c1", "甲方群", "group", null, "s1", "甲方",
                "尽快打款，下午要", true, "{}", EventPriority.P1, "重要", false, null, now, now, now);
    }
}
