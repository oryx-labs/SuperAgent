package com.superagent.event;

import com.superagent.api.inbox.RuleSuggestionDto;
import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The same source filed away as noise again and again becomes a suggestion to block it. */
class InboxRuleSuggestionsTest {

    private static final Instant NOW = Instant.parse("2026-11-05T02:00:00Z");

    private final Map<String, EventCluster> clusters = new LinkedHashMap<>();
    private final List<EventDecision> decisions = new ArrayList<>();
    private final Set<String> links = new LinkedHashSet<>();
    private final Map<String, InboxEvent> events = new LinkedHashMap<>();

    private final EventClusterStore clusterStore = new EventClusterStore() {
        @Override public Optional<EventCluster> find(String key) { return Optional.empty(); }
        @Override public Optional<EventCluster> findById(String id) {
            return clusters.values().stream().filter(c -> c.id().equals(id)).findFirst();
        }
        @Override public EventCluster save(EventCluster c) { clusters.put(c.id(), c); return c; }
        @Override public List<EventCluster> byOwner(String owner, int limit) {
            return clusters.values().stream().filter(c -> owner.equals(c.owner())).limit(limit).toList();
        }
        @Override public List<EventCluster> byProject(String projectId, int limit) { return List.of(); }
    };

    private final EventDecisionStore decisionStore = new EventDecisionStore() {
        @Override public void add(EventDecision d) { decisions.add(d); }
        @Override public List<EventDecision> byCluster(String clusterId, int limit) {
            return decisions.stream().filter(d -> d.clusterId().equals(clusterId)).limit(limit).toList();
        }
    };

    private final EventLinkStore linkStore = new EventLinkStore() {
        @Override public boolean link(String clusterId, String linkType, String target) {
            return links.add(clusterId + "|" + linkType + "|" + target);
        }
        @Override public boolean unlink(String clusterId, String linkType, String target) {
            return links.remove(clusterId + "|" + linkType + "|" + target);
        }
        @Override public List<String> targets(String clusterId, String linkType) {
            String prefix = clusterId + "|" + linkType + "|";
            return links.stream().filter(l -> l.startsWith(prefix)).map(l -> l.substring(prefix.length())).toList();
        }
    };

    private final InboxEventStore eventStore = new InboxEventStore() {
        @Override public boolean insertIfAbsent(InboxEvent e) { events.put(e.id(), e); return true; }
        @Override public void update(InboxEvent e) { events.put(e.id(), e); }
        @Override public List<InboxEvent> pending(String owner, EventPriority p, int limit) { return List.of(); }
        @Override public List<InboxEvent> recent(String owner, int limit) { return List.copyOf(events.values()); }
        @Override public List<InboxEvent> deliverable(String owner, Instant a, String id, int limit) { return List.of(); }
        @Override public List<InboxEvent> deliverableProject(String p, Instant a, String id, int limit) { return List.of(); }
        @Override public List<InboxEvent> export(Instant f, Instant t, String o, int limit) { return List.of(); }
        @Override public Optional<InboxEvent> findEvent(String id) { return Optional.ofNullable(events.get(id)); }
        @Override public List<InboxEvent> findByExternal(String s, String id) { return List.of(); }
        @Override public int deleteBefore(Instant at) { return 0; }
    };

    private final InboxRuleSuggestions suggestions =
            new InboxRuleSuggestions(clusterStore, decisionStore, linkStore, eventStore);

    {
        suggestions.useClock(() -> NOW);
    }

    private void noise(String index, String source) {
        EventCluster c = clusterStore.save(EventCluster.open("k" + index, EventCluster.USER, "ada", null,
                "话题" + index, NOW));
        EventDecision d = new EventDecision("d" + index, c.id(), "feedback", "noise", 1.0, "促销",
                EventDecision.BY_HUMAN, NOW.minusSeconds(3600));
        decisionStore.add(d);
        linkStore.link(c.id(), "message", "m" + index);
        events.put("m" + index, new InboxEvent("m" + index, "ada", source, "x" + index, "c1", "群" + index, "group",
                null, "u1", "某人", "促销消息", false, null, EventPriority.P2, "理由", false, null, NOW, NOW, NOW,
                "text", null, "user", null, null, null, null, null));
    }

    @Test
    void threeNoiseCorrectionsOnASourceSuggestBlockingIt() {
        noise("1", EventSource.FEISHU);
        noise("2", EventSource.FEISHU);
        noise("3", EventSource.FEISHU);

        List<RuleSuggestionDto> out = suggestions.list("ada");

        assertThat(out).hasSize(1);
        assertThat(out.get(0).kind()).isEqualTo("source");
        assertThat(out.get(0).value()).isEqualTo(EventSource.FEISHU);
        assertThat(out.get(0).count()).isEqualTo(3);
        assertThat(out.get(0).suggestion()).contains("屏蔽来源");
    }

    @Test
    void twoCorrectionsAreNotEnough() {
        noise("1", EventSource.DINGTALK);
        noise("2", EventSource.DINGTALK);

        assertThat(suggestions.list("ada")).isEmpty();
    }

    @Test
    void machineDecisionsDoNotCount() {
        noise("1", EventSource.FEISHU);
        EventCluster c = clusterStore.save(EventCluster.open("k9", EventCluster.USER, "ada", null, "话题", NOW));
        decisionStore.add(new EventDecision("d9", c.id(), "triage", "ignore", 1.0, "规则",
                EventDecision.BY_RULE, NOW));

        assertThat(suggestions.list("ada")).isEmpty();
    }
}
