package com.superagent.event.cluster;

import com.superagent.core.error.NotFoundException;
import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What a person says about a cluster: this is noise, open it again, I'll come back to it later, this is done, these
 * messages belong together, or that one doesn't belong here. Each move is written as a decision (by human), so the
 * rules can later be tuned from what people actually corrected.
 */
@Service
public class ClusterFeedbackService {

    static final String FEEDBACK = "feedback";
    static final String NOISE = "noise";
    static final String REOPEN = "reopen";
    static final String DONE = "done";
    static final String SNOOZE = "snooze";
    static final String MERGE = "merge";
    static final String SPLIT = "split";

    private final EventClusterStore clusters;
    private final EventDecisionStore decisions;
    private final EventLinkStore links;

    public ClusterFeedbackService(EventClusterStore clusters, EventDecisionStore decisions, EventLinkStore links) {
        this.clusters = clusters;
        this.decisions = decisions;
        this.links = links;
    }

    /** Not worth anyone's attention: archived, and the rule engine can learn the pattern from the reason given. */
    public EventCluster markNoise(String owner, String clusterId, String why) {
        EventCluster cluster = require(owner, clusterId);
        return move(cluster, EventCluster.State.ARCHIVED, NOISE, why == null ? "用户标记为噪音" : why);
    }

    /** Back into the open list, e.g. after SuperAgent ignored something it should have handled. */
    public EventCluster reopen(String owner, String clusterId, String why) {
        EventCluster cluster = require(owner, clusterId);
        return move(cluster, EventCluster.State.OPEN, REOPEN, why == null ? "用户重新打开" : why);
    }

    /** Handled on the human side; the cluster stays as the record of what it was. */
    public EventCluster markDone(String owner, String clusterId, String why) {
        EventCluster cluster = require(owner, clusterId);
        return move(cluster, EventCluster.State.DONE, DONE, why == null ? "用户标记完成" : why);
    }

    /**
     * Put it aside until {@code until}: the cluster waits on the human side, and later activity still reaches them —
     * this only records the deferral, it never suppresses a new urgent message.
     */
    public EventCluster snooze(String owner, String clusterId, Duration forHowLong) {
        EventCluster cluster = require(owner, clusterId);
        Duration wait = forHowLong == null || forHowLong.isNegative() || forHowLong.isZero()
                ? Duration.ofHours(1) : forHowLong;
        return move(cluster, EventCluster.State.WAITING_HUMAN, SNOOZE,
                "稍后提醒：" + Instant.now().plus(wait));
    }

    /** Two clusters were one thing: the messages move over and the source cluster is archived as merged. */
    public EventCluster merge(String owner, String fromId, String intoId) {
        if (fromId.equals(intoId)) {
            throw new IllegalArgumentException("不能把事件合并到自己");
        }
        EventCluster from = require(owner, fromId);
        EventCluster into = require(owner, intoId);
        List<String> messages = links.targets(from.id(), "message");
        for (String message : messages) {
            links.link(into.id(), "message", message);
            links.unlink(from.id(), "message", message);
        }
        // Conversations that had merged into the source follow it to the target.
        for (String alias : links.targets(from.id(), "alias")) {
            links.link(into.id(), "alias", alias);
            links.unlink(from.id(), "alias", alias);
        }
        Instant now = Instant.now();
        decisions.add(EventDecision.of(into.id(), FEEDBACK, MERGE, 1.0,
                "合并了「" + from.title() + "」的 " + messages.size() + " 条消息", EventDecision.BY_HUMAN, now));
        decisions.add(EventDecision.of(from.id(), FEEDBACK, MERGE, 1.0,
                "已并入「" + into.title() + "」", EventDecision.BY_HUMAN, now));
        clusters.save(from.withSummary("已并入「" + into.title() + "」", now)
                .withState(EventCluster.State.ARCHIVED, now));
        return clusters.save(into.withState(EventCluster.State.OPEN, now));
    }

    /**
     * These messages are their own thing: a new cluster takes them (key = the old one plus a suffix, so the same
     * split repeated is a new cluster each time a person asks for it).
     */
    public EventCluster split(String owner, String clusterId, List<String> messageIds) {
        EventCluster from = require(owner, clusterId);
        List<String> wanted = messageIds == null ? List.of()
                : messageIds.stream().filter(id -> id != null && !id.isBlank()).distinct().toList();
        List<String> carried = links.targets(from.id(), "message");
        if (wanted.isEmpty() || !carried.containsAll(wanted)) {
            throw new IllegalArgumentException("拆分出来的消息必须都属于这个事件");
        }
        Instant now = Instant.now();
        EventCluster created = clusters.save(EventCluster.open(
                from.clusterKey() + "#split:" + UUID.randomUUID(),
                from.scope(), from.owner(), from.projectId(), from.title() + "（拆分）", now)
                .withState(EventCluster.State.OPEN, now));
        for (String message : wanted) {
            links.link(created.id(), "message", message);
            links.unlink(from.id(), "message", message);
        }
        decisions.add(EventDecision.of(created.id(), FEEDBACK, SPLIT, 1.0,
                "从「" + from.title() + "」拆出 " + wanted.size() + " 条消息", EventDecision.BY_HUMAN, now));
        decisions.add(EventDecision.of(from.id(), FEEDBACK, SPLIT, 1.0,
                "拆出 " + wanted.size() + " 条消息到新事件", EventDecision.BY_HUMAN, now));
        return created;
    }

    public EventCluster require(String owner, String clusterId) {
        return clusters.findById(clusterId)
                .filter(c -> owner.equals(c.owner()) && EventCluster.USER.equals(c.scope()))
                .orElseThrow(() -> new NotFoundException("没有这个事件"));
    }

    /** A project's cluster, for anyone the caller has already checked is a member of that project. */
    public EventCluster requireProject(String projectId, String clusterId) {
        return clusters.findById(clusterId)
                .filter(c -> EventCluster.PROJECT.equals(c.scope()) && projectId.equals(c.projectId()))
                .orElseThrow(() -> new NotFoundException("没有这个项目事件"));
    }

    /** Project-scoped counterparts of the owner's moves; the caller has checked project membership. */
    public EventCluster markNoiseInProject(String projectId, String clusterId, String why) {
        return move(requireProject(projectId, clusterId), EventCluster.State.ARCHIVED, NOISE,
                why == null ? "项目成员标记为噪音" : why);
    }

    public EventCluster reopenInProject(String projectId, String clusterId, String why) {
        return move(requireProject(projectId, clusterId), EventCluster.State.OPEN, REOPEN,
                why == null ? "项目成员重新打开" : why);
    }

    public EventCluster doneInProject(String projectId, String clusterId, String why) {
        return move(requireProject(projectId, clusterId), EventCluster.State.DONE, DONE,
                why == null ? "项目成员标记完成" : why);
    }

    /** Project-scoped snooze: put the event aside without touching the project's own state machine. */
    public EventCluster snoozeInProject(String projectId, String clusterId, Duration forHowLong) {
        EventCluster cluster = requireProject(projectId, clusterId);
        Duration wait = forHowLong == null || forHowLong.isNegative() || forHowLong.isZero()
                ? Duration.ofHours(1) : forHowLong;
        return move(cluster, EventCluster.State.WAITING_HUMAN, SNOOZE,
                "稍后提醒：" + Instant.now().plus(wait));
    }

    private EventCluster move(EventCluster cluster, EventCluster.State state, String action, String why) {
        Instant now = Instant.now();
        decisions.add(EventDecision.of(cluster.id(), FEEDBACK, action, 1.0, why, EventDecision.BY_HUMAN, now));
        return clusters.save(cluster.withState(state, now));
    }
}
