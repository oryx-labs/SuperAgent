package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxEventStore;
import com.superagent.core.inbox.InboxNotifyRequested;
import com.superagent.core.inbox.InboxSettings;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStatus;
import com.superagent.core.project.ProjectStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** A project event that sits untouched with an unhandled urgent message nudges the project owner — once. */
class ProjectNudgeServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-05T02:00:00Z");

    private final List<Project> projects = new ArrayList<>();
    private final Map<String, EventCluster> clusters = new LinkedHashMap<>();
    private final Map<String, String> links = new LinkedHashMap<>();
    private final Map<String, InboxEvent> events = new LinkedHashMap<>();
    private final List<EventDecision> decisions = new ArrayList<>();
    private final List<InboxNotifyRequested> notified = new ArrayList<>();
    private final Map<String, String> settings = new HashMap<>();

    private final ProjectStore projectStore = new ProjectStore() {
        @Override public void save(Project p) { projects.add(p); }
        @Override public Optional<Project> find(String id) {
            return projects.stream().filter(p -> p.id().equals(id)).findFirst();
        }
        @Override public List<Project> list() { return projects; }
        @Override public void saveMember(com.superagent.core.project.ProjectMember m) { }
        @Override public List<com.superagent.core.project.ProjectMember> members(String projectId) { return List.of(); }
        @Override public List<String> projectsOf(String username) { return List.of(); }
    };

    private final EventClusterStore clusterStore = new EventClusterStore() {
        @Override public Optional<EventCluster> find(String key) { return Optional.empty(); }
        @Override public Optional<EventCluster> findById(String id) { return Optional.ofNullable(clusters.get(id)); }
        @Override public EventCluster save(EventCluster c) { clusters.put(c.id(), c); return c; }
        @Override public List<EventCluster> byOwner(String owner, int limit) { return List.of(); }
        @Override public List<EventCluster> byProject(String projectId, int limit) {
            return clusters.values().stream()
                    .filter(c -> EventCluster.PROJECT.equals(c.scope()) && projectId.equals(c.projectId()))
                    .limit(limit).toList();
        }
    };

    private final EventLinkStore linkStore = new EventLinkStore() {
        @Override public boolean link(String clusterId, String linkType, String target) {
            links.put(clusterId + "|" + target, target); return true;
        }
        @Override public boolean unlink(String c, String t, String target) { return false; }
        @Override public List<String> targets(String clusterId, String linkType) {
            return links.keySet().stream().filter(k -> k.startsWith(clusterId + "|"))
                    .map(k -> k.substring(clusterId.length() + 1)).toList();
        }
    };

    private final InboxEventStore eventStore = new InboxEventStore() {
        @Override public boolean insertIfAbsent(InboxEvent e) { events.put(e.id(), e); return true; }
        @Override public void update(InboxEvent e) { events.put(e.id(), e); }
        @Override public List<InboxEvent> pending(String o, EventPriority p, int l) { return List.of(); }
        @Override public List<InboxEvent> recent(String o, int l) { return List.of(); }
        @Override public List<InboxEvent> deliverable(String o, Instant a, String i, int l) { return List.of(); }
        @Override public List<InboxEvent> deliverableProject(String p, Instant a, String i, int l) { return List.of(); }
        @Override public List<InboxEvent> export(Instant f, Instant t, String o, int l) { return List.of(); }
        @Override public Optional<InboxEvent> findEvent(String id) { return Optional.ofNullable(events.get(id)); }
        @Override public List<InboxEvent> findByExternal(String s, String id) { return List.of(); }
        @Override public int deleteBefore(Instant at) { return 0; }
    };

    private final EventDecisionStore decisionStore = new EventDecisionStore() {
        @Override public void add(EventDecision d) { decisions.add(d); }
        @Override public List<EventDecision> byCluster(String id, int limit) {
            return decisions.stream().filter(d -> d.clusterId().equals(id)).limit(limit).toList();
        }
    };

    private final ProjectNudgeService nudge = new ProjectNudgeService(projectStore, clusterStore, linkStore,
            eventStore, decisionStore, event -> notified.add((InboxNotifyRequested) event));

    {
        nudge.setSettings(new com.superagent.core.settings.SystemSettingStore() {
            @Override public Map<String, String> all() { return settings; }
            @Override public void put(String key, String value) { settings.put(key, value); }
        });
        nudge.useClock(() -> NOW);
    }

    private Project project(String id, String owner) {
        Project p = new Project(id, "项目" + id, null, owner, ProjectStatus.ACTIVE, NOW, NOW, null);
        projects.add(p);
        return p;
    }

    private EventCluster cluster(String projectId, Duration age, EventCluster.State state) {
        EventCluster c = EventCluster.open("k" + projectId, EventCluster.PROJECT, projectId, projectId,
                "客户投诉", NOW.minus(age)).withState(state, NOW.minus(age));
        clusterStore.save(c);
        return c;
    }

    private void message(EventCluster c, String id, EventPriority priority, String handling) {
        linkStore.link(c.id(), "message", id);
        events.put(id, new InboxEvent(id, "ada", EventSource.FEISHU, "x" + id, "c1", "项目群", "group", null, "u1",
                "客户", "进度怎么还没更新", true, null, priority, "理由", handling != null, handling,
                NOW.minus(Duration.ofHours(30)), NOW.minus(Duration.ofHours(30)), NOW.minus(Duration.ofHours(30)),
                "text", null, "user", null, null, null, null, null));
    }

    @Test
    void anUntouchedProjectEventNudgesItsOwnerOnce() {
        project("p1", "boss");
        EventCluster c = cluster("p1", Duration.ofHours(30), EventCluster.State.ACTIVE);
        message(c, "m1", EventPriority.P1, null);

        assertThat(nudge.nudge(NOW)).isEqualTo(1);
        assertThat(notified).hasSize(1);
        assertThat(notified.get(0).owner()).isEqualTo("boss");
        assertThat(notified.get(0).text()).contains("项目提醒").contains("还没处理");
        assertThat(decisions).extracting(EventDecision::action).contains("notify");

        assertThat(nudge.nudge(NOW)).isZero(); // already said once inside the window
    }

    @Test
    void handledOrRoutineMessagingDoesNotNudge() {
        project("p1", "boss");
        EventCluster c = cluster("p1", Duration.ofHours(30), EventCluster.State.ACTIVE);
        message(c, "m1", EventPriority.P1, "read");
        message(c, "m2", EventPriority.P2, null);

        assertThat(nudge.nudge(NOW)).isZero();
        assertThat(notified).isEmpty();
    }

    @Test
    void aFreshEventWaitsAndAClosedOneIsLeftAlone() {
        project("p1", "boss");
        EventCluster fresh = cluster("p1", Duration.ofHours(1), EventCluster.State.ACTIVE);
        message(fresh, "m1", EventPriority.P0, null);
        EventCluster done = cluster("p2", Duration.ofHours(30), EventCluster.State.DONE);
        message(done, "m2", EventPriority.P0, null);

        assertThat(nudge.nudge(NOW)).isZero();
    }

    @Test
    void theWindowAndTheSwitchComeFromTheCompanySettings() {
        project("p1", "boss");
        EventCluster c = cluster("p1", Duration.ofHours(30), EventCluster.State.ACTIVE);
        message(c, "m1", EventPriority.P1, null);
        settings.put(InboxSettings.PROJECT_NUDGE_HOURS, "48");

        assertThat(nudge.nudge(NOW)).isZero();

        settings.put(InboxSettings.PROJECT_NUDGE_HOURS, "24");
        settings.put(InboxSettings.PROJECT_NUDGE, "false");
        assertThat(nudge.nudge(NOW)).isZero();
    }
}
