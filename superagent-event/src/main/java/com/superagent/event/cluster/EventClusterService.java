package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Groups stored inbox messages into the thing they are about, and records what triage decided. Deterministic for now:
 * a conversation (channel + chat + thread, or the event itself when there is no chat) is one cluster per owner, or
 * one per project when the message is filed under a project. Ignored messages form no cluster.
 */
@Service
public class EventClusterService {

    static final int TITLE_MAX = 80;
    /** A conversation's link to the cluster it merged into, so later messages from it keep landing there. */
    static final String ALIAS = "alias";

    private final EventClusterStore clusters;
    private final EventDecisionStore decisions;
    private final EventLinkStore links;
    /** What to do about the cluster; null in tests, where only the triage row is written. */
    private DecisionEngine engine;
    /** Finds a cluster about the same named thing in another conversation; null: one cluster per conversation. */
    private ClusterMerger merger;

    public EventClusterService(EventClusterStore clusters, EventDecisionStore decisions, EventLinkStore links) {
        this.clusters = clusters;
        this.decisions = decisions;
        this.links = links;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEngine(DecisionEngine engine) {
        this.engine = engine;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMerger(ClusterMerger merger) {
        this.merger = merger;
    }

    /** The cluster a stored message belongs to; null when triage ignored the message. */
    public EventCluster observe(InboxEvent e) {
        if (e.priority() == EventPriority.IGNORE) {
            return null;
        }
        Instant at = e.receivedAt() == null ? Instant.now() : e.receivedAt();
        String key = key(e);
        EventCluster cluster = clusters.find(key).orElse(null);
        ClusterMerger.Match merged = null;
        if (cluster == null) {
            // A conversation that merged once stays where it went: later messages from it rejoin the same cluster
            // even when they no longer mention the shared name.
            cluster = links.clusterOf(ALIAS, key).flatMap(clusters::findById).orElse(null);
        }
        if (cluster == null && merger != null) {
            // Nobody has seen this conversation yet: it may be about something already open elsewhere.
            merged = merger.target(e, at).orElse(null);
            cluster = merged == null ? null : merged.cluster();
        }
        if (cluster == null) {
            cluster = EventCluster.open(key, scope(e), e.owner(), e.projectId(), title(e), at);
        }
        EventCluster next = cluster.touched(e.id(), at);
        if (next.state() == EventCluster.State.OPEN
                && (e.priority() == EventPriority.P0 || e.priority() == EventPriority.P1)) {
            next = next.withState(EventCluster.State.ACTIVE, at);
        }
        next = clusters.save(next);
        links.link(next.id(), "message", e.id());
        if (merged != null) {
            links.link(next.id(), ALIAS, key);
            decisions.add(EventDecision.of(next.id(), EventDecision.AGGREGATE, EventDecision.MERGE, 0.8,
                    "跨会话同实体：" + String.join("、", merged.shared()), EventDecision.BY_RULE, at));
        }
        decisions.add(EventDecision.of(next.id(), EventDecision.TRIAGE, action(e), 1.0,
                e.triageReason(), EventDecision.BY_RULE, at));
        if (engine != null) {
            // What the cluster should become, decided in one place; the decision is kept even when it is the floor.
            decisions.add(engine.decideWithoutRecording(next, e, at));
        }
        return next;
    }

    /** The stable key: scope (person / project) + who + the conversation or the message itself. */
    static String key(InboxEvent e) {
        boolean project = e.projectId() != null && !e.projectId().isBlank();
        String who = project ? e.projectId() : e.owner();
        String anchor;
        if (e.threadId() != null && !e.threadId().isBlank()) {
            anchor = e.source() + ":" + e.threadId();
        } else if (e.chatId() != null && !e.chatId().isBlank()) {
            anchor = e.source() + ":" + e.chatId();
        } else {
            anchor = e.source() + ":" + e.externalId();
        }
        return (project ? EventCluster.PROJECT : EventCluster.USER) + "|" + who + "|" + anchor;
    }

    static String scope(InboxEvent e) {
        return e.projectId() != null && !e.projectId().isBlank() ? EventCluster.PROJECT : EventCluster.USER;
    }

    static String action(InboxEvent e) {
        return e.priority() == EventPriority.P0 ? EventDecision.NOTIFY : EventDecision.RECORD;
    }

    static String title(InboxEvent e) {
        String text = e.text() == null ? "" : e.text().strip().replaceAll("\\s+", " ");
        if (text.isEmpty()) {
            return "[无文本消息]";
        }
        return text.length() > TITLE_MAX ? text.substring(0, TITLE_MAX) + "…" : text;
    }
}
