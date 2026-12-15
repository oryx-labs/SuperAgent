package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import com.superagent.core.inbox.InboxNotifyRequested;
import com.superagent.core.inbox.InboxSettings;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStore;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

/**
 * The project SuperAgent's first move: when a project event with an unhandled urgent message has been sitting untouched
 * for the configured window (default 24 hours), the project owner is told once — not repeatedly. It only nudges; the
 * project's people and its lead agent still decide what to do.
 */
@Service
public class ProjectNudgeService {

    static final String ADVANCE = "advance";
    static final String NUDGE = "notify";
    private static final int CLUSTERS = 200;

    private final ProjectStore projects;
    private final EventClusterStore clusters;
    private final EventLinkStore links;
    private final InboxEventStore events;
    private final EventDecisionStore decisions;
    private final ApplicationEventPublisher publisher;
    private com.superagent.core.settings.SystemSettingStore settings; // null: the defaults apply
    private Supplier<Instant> clock = Instant::now;

    public ProjectNudgeService(ProjectStore projects, EventClusterStore clusters, EventLinkStore links,
                               InboxEventStore events, EventDecisionStore decisions,
                               ApplicationEventPublisher publisher) {
        this.projects = projects;
        this.clusters = clusters;
        this.links = links;
        this.events = events;
        this.decisions = decisions;
        this.publisher = publisher;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSettings(com.superagent.core.settings.SystemSettingStore settings) {
        this.settings = settings;
    }

    void useClock(Supplier<Instant> clock) {
        this.clock = clock;
    }

    /** Nudges project owners about events that have been sitting; returns how many nudges went out. */
    public int nudge(Instant now) {
        var all = settings == null ? java.util.Map.<String, String>of() : settings.all();
        if (!InboxSettings.projectNudge(all)) {
            return 0;
        }
        Duration window = Duration.ofHours(InboxSettings.projectNudgeHours(all));
        Instant cutoff = now.minus(window);
        int sent = 0;
        for (Project project : projects.list()) {
            if (project.archived() || project.owner() == null) {
                continue;
            }
            for (EventCluster cluster : clusters.byProject(project.id(), CLUSTERS)) {
                if (!sitting(cluster, cutoff) || nudgedRecently(cluster, cutoff)) {
                    continue;
                }
                List<InboxEvent> waiting = urgentWaiting(cluster);
                if (waiting.isEmpty()) {
                    continue;
                }
                publisher.publishEvent(new InboxNotifyRequested(project.owner(), text(project, cluster, waiting)));
                decisions.add(EventDecision.of(cluster.id(), ADVANCE, NUDGE, 0.7,
                        "停在这里超过 " + window.toHours() + " 小时，提醒项目负责人", EventDecision.BY_RULE, now));
                sent++;
            }
        }
        return sent;
    }

    private static boolean sitting(EventCluster cluster, Instant cutoff) {
        boolean open = cluster.state() == EventCluster.State.ACTIVE
                || cluster.state() == EventCluster.State.WAITING_HUMAN;
        return open && cluster.lastActivityAt() != null && !cluster.lastActivityAt().isAfter(cutoff);
    }

    /** An urgent / important message in the cluster that nobody has handled. */
    private List<InboxEvent> urgentWaiting(EventCluster cluster) {
        return links.targets(cluster.id(), "message").stream()
                .map(events::findEvent)
                .flatMap(java.util.Optional::stream)
                .filter(e -> e.handling() == null)
                .filter(e -> e.priority() == EventPriority.P0 || e.priority() == EventPriority.P1)
                .toList();
    }

    private boolean nudgedRecently(EventCluster cluster, Instant cutoff) {
        return decisions.byCluster(cluster.id(), 200).stream()
                .anyMatch(d -> ADVANCE.equals(d.stage()) && NUDGE.equals(d.action())
                        && (d.createdAt() == null || d.createdAt().isAfter(cutoff)));
    }

    private static String text(Project project, EventCluster cluster, List<InboxEvent> waiting) {
        String first = waiting.get(0).text() == null ? cluster.title() : waiting.get(0).text();
        return "【项目提醒】「" + project.name() + "」有 " + waiting.size() + " 条要紧消息还没处理："
                + (first.length() > 80 ? first.substring(0, 80) + "…" : first);
    }
}
