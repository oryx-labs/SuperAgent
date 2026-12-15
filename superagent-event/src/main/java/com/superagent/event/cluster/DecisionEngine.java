package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * What a cluster should become, decided in one place and recorded as it is made. Policies (a rule today, a model or a
 * learned rule later) run in order; when none speaks, the built-in priority floor applies: urgent → notify, important
 * and routine → record. The decision is append-only, so a different threshold can be replayed later.
 */
@Service
public class DecisionEngine {

    static final String DECIDE = "decide";

    private final List<DecisionPolicy> policies;
    private com.superagent.core.inbox.EventDecisionStore decisions; // null in tests: the caller records
    private com.superagent.core.settings.SystemSettingStore settings; // null: the floor always applies

    public DecisionEngine(List<DecisionPolicy> policies) {
        this.policies = policies == null ? List.of()
                : policies.stream().sorted(Comparator.comparingInt(DecisionPolicy::order)).toList();
    }

    @Autowired(required = false)
    void setDecisions(com.superagent.core.inbox.EventDecisionStore decisions) {
        this.decisions = decisions;
    }

    @Autowired(required = false)
    void setSettings(com.superagent.core.settings.SystemSettingStore settings) {
        this.settings = settings;
    }

    /** The decision for this message, recorded when a store is wired. */
    public EventDecision decide(EventCluster cluster, InboxEvent event, Instant at) {
        EventDecision decision = decideWithoutRecording(cluster, event, at);
        if (decisions != null && cluster != null) {
            decisions.add(decision);
        }
        return decision;
    }

    /** The decision itself, without recording it: used inside the pipeline, which writes its own row. */
    public EventDecision decideWithoutRecording(EventCluster cluster, InboxEvent event, Instant at) {
        String clusterId = cluster == null ? null : cluster.id();
        double threshold = settings == null ? 0
                : com.superagent.core.inbox.InboxSettings.actionThreshold(settings.all());
        for (DecisionPolicy policy : policies) {
            Optional<DecisionPolicy.Decision> decided = policy.decide(cluster, event);
            if (decided.isPresent()) {
                DecisionPolicy.Decision d = decided.get();
                if (d.confidence() < threshold) {
                    // Not sure enough to act on: the priority floor decides, and the reason says why.
                    return EventDecision.of(clusterId, DECIDE, floor(event), d.confidence(),
                            d.reason() + "（置信度 " + d.confidence() + " 低于门槛 " + threshold + "，按优先级兜底）",
                            EventDecision.BY_RULE, at);
                }
                return EventDecision.of(clusterId, DECIDE, d.action(), d.confidence(), d.reason(),
                        d.by() == null ? EventDecision.BY_RULE : d.by(), at);
            }
        }
        return EventDecision.of(clusterId, DECIDE, floor(event), 0.6, floorReason(event),
                EventDecision.BY_RULE, at);
    }

    static String floor(InboxEvent event) {
        return event != null && event.priority() == EventPriority.P0
                ? EventDecision.NOTIFY : EventDecision.RECORD;
    }

    static String floorReason(InboxEvent event) {
        if (event == null) {
            return "没有可判断的消息";
        }
        return switch (event.priority()) {
            case P0 -> "紧急消息，先提醒";
            case P1 -> "重要消息，先记录";
            case P2 -> "例行消息，记录即可";
            case IGNORE -> "已过滤";
        };
    }
}
