package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.InboxEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** What a cluster becomes: a policy first, the priority floor otherwise, and every decision is named. */
class DecisionEngineTest {

    private static final Instant NOW = Instant.parse("2026-11-05T02:00:00Z");

    private static InboxEvent event(EventPriority priority) {
        return new InboxEvent("e1", "ada", EventSource.FEISHU, "x1", "c1", "群", "group", null, "u1", "老王",
                "请尽快出报价单", true, null, priority, "理由", false, null, NOW, NOW, NOW, "text", null, "user",
                null, null, null, null, null);
    }

    private static EventCluster cluster() {
        return EventCluster.open("k1", EventCluster.USER, "ada", null, "报价", NOW);
    }

    @Test
    void withoutPoliciesThePriorityFloorApplies() {
        DecisionEngine engine = new DecisionEngine(List.of());

        EventDecision urgent = engine.decideWithoutRecording(cluster(), event(EventPriority.P0), NOW);
        EventDecision routine = engine.decideWithoutRecording(cluster(), event(EventPriority.P2), NOW);

        assertThat(urgent.stage()).isEqualTo(DecisionEngine.DECIDE);
        assertThat(urgent.action()).isEqualTo(EventDecision.NOTIFY);
        assertThat(routine.action()).isEqualTo(EventDecision.RECORD);
        assertThat(routine.by()).isEqualTo(EventDecision.BY_RULE);
    }

    @Test
    void aPolicySpeaksFirstAndItsNameIsKept() {
        DecisionPolicy policy = new DecisionPolicy() {
            @Override public int order() { return 1; }
            @Override public Optional<DecisionPolicy.Decision> decide(EventCluster c, InboxEvent e) {
                return Optional.of(new DecisionPolicy.Decision(EventDecision.TODO, 0.8,
                        "消息明确要求做事", "model"));
            }
        };
        DecisionEngine engine = new DecisionEngine(List.of(policy));

        EventDecision d = engine.decideWithoutRecording(cluster(), event(EventPriority.P2), NOW);

        assertThat(d.action()).isEqualTo(EventDecision.TODO);
        assertThat(d.confidence()).isEqualTo(0.8);
        assertThat(d.by()).isEqualTo("model");
    }

    @Test
    void policiesRunInOrder() {
        DecisionPolicy late = new DecisionPolicy() {
            @Override public int order() { return 50; }
            @Override public Optional<DecisionPolicy.Decision> decide(EventCluster c, InboxEvent e) {
                return Optional.of(new DecisionPolicy.Decision(EventDecision.RECORD, 0.5, "晚", "late"));
            }
        };
        DecisionPolicy early = new DecisionPolicy() {
            @Override public int order() { return 10; }
            @Override public Optional<DecisionPolicy.Decision> decide(EventCluster c, InboxEvent e) {
                return Optional.of(new DecisionPolicy.Decision(EventDecision.NOTIFY, 0.9, "早", "early"));
            }
        };

        EventDecision d = new DecisionEngine(List.of(late, early))
                .decideWithoutRecording(cluster(), event(EventPriority.P2), NOW);

        assertThat(d.by()).isEqualTo("early");
    }

    @Test
    void aPolicyBelowTheThresholdFallsBackToThePriorityFloor() {
        DecisionPolicy unsure = new DecisionPolicy() {
            @Override public int order() { return 1; }
            @Override public Optional<DecisionPolicy.Decision> decide(EventCluster c, InboxEvent e) {
                return Optional.of(new DecisionPolicy.Decision(EventDecision.TODO, 0.4, "有点像要做事", "model"));
            }
        };
        java.util.Map<String, String> values = new java.util.HashMap<>();
        values.put(com.superagent.core.inbox.InboxSettings.ACTION_THRESHOLD, "0.7");
        DecisionEngine engine = new DecisionEngine(List.of(unsure));
        engine.setSettings(new com.superagent.core.settings.SystemSettingStore() {
            @Override public java.util.Map<String, String> all() { return values; }
            @Override public void put(String key, String value) { values.put(key, value); }
        });

        EventDecision d = engine.decideWithoutRecording(cluster(), event(EventPriority.P2), NOW);

        assertThat(d.action()).isEqualTo(EventDecision.RECORD);
        assertThat(d.reason()).contains("低于门槛");
    }
}
