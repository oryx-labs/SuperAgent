package com.superagent.event.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItemAdvancer;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A personal event cluster that has been waiting on its owner for hours gets one nudge a day. Projects already have
 * their own nudge (the project owner is told when project events sit untouched), so this one handles only a person's
 * own clusters.
 */
@Component
public class EventClusterAdvancer implements WorkItemAdvancer {

    static final Duration STALE = Duration.ofHours(4);
    private static final int LIMIT = 50;

    private final EventClusterStore clusters;
    private final NoticeStore notices;

    public EventClusterAdvancer(EventClusterStore clusters, NoticeStore notices) {
        this.clusters = clusters;
        this.notices = notices;
    }

    @Override
    public WorkItemType type() {
        return WorkItemType.EVENT_CLUSTER;
    }

    @Override
    public List<AdvanceCandidate> waiting() {
        Instant now = Instant.now();
        String day = String.valueOf(now.getEpochSecond() / 86_400);
        return clusters.waitingHumanBefore(now.minus(STALE), LIMIT).stream()
                .filter(c -> c.owner() != null && !c.owner().isBlank())
                .map(c -> new AdvanceCandidate(type(), c.id(), c.owner(), c.projectId(), c.title(), WaitKind.STALE,
                        "cluster:" + c.id() + ":" + day, why(c)))
                .toList();
    }

    private static String why(EventCluster c) {
        return "这件事已经几个小时没有动静，还在等你处理"
                + (c.summary() == null || c.summary().isBlank() ? "" : "：" + c.summary());
    }

    @Override
    public boolean remind(AdvanceCandidate item, String reason) {
        String key = "cluster:" + item.refId();
        String title = item.title() == null || item.title().isBlank() ? "收件箱里有一件事在等你" : item.title();
        Notice existing = notices.findByKey(item.owner(), key).orElse(null);
        if (existing != null) {
            notices.save(existing.with(Notice.Kind.CONFIRM, Notice.State.OPEN, title, reason, existing.actor()));
        } else {
            Instant now = Instant.now();
            notices.save(new Notice(UUID.randomUUID().toString(), item.owner(), key, Notice.Kind.CONFIRM,
                    Notice.State.OPEN, title, reason, "SuperAgent", null, null, now, now));
        }
        return true;
    }
}
