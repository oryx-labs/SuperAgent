package com.superagent.event.cluster;

import com.superagent.api.inbox.EventClusterDto;
import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a person does with a cluster: dismiss it as noise, reopen it, snooze it, finish it, merge or split. */
class ClusterFeedbackServiceTest {

    private final Map<String, EventCluster> byId = new LinkedHashMap<>();
    private final Map<String, EventCluster> byKey = new LinkedHashMap<>();
    private final List<EventDecision> decisions = new ArrayList<>();
    private final Set<String> links = new LinkedHashSet<>();

    private final EventClusterStore clusterStore = new EventClusterStore() {
        @Override public Optional<EventCluster> find(String clusterKey) {
            return Optional.ofNullable(byKey.get(clusterKey));
        }

        @Override public Optional<EventCluster> findById(String id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override public EventCluster save(EventCluster cluster) {
            byId.put(cluster.id(), cluster);
            byKey.put(cluster.clusterKey(), cluster);
            return cluster;
        }

        @Override public List<EventCluster> byOwner(String owner, int limit) {
            return byId.values().stream().filter(c -> owner.equals(c.owner())).limit(limit).toList();
        }

        @Override public List<EventCluster> byProject(String projectId, int limit) {
            return byId.values().stream().filter(c -> projectId.equals(c.projectId())).limit(limit).toList();
        }
    };

    private final EventDecisionStore decisionStore = new EventDecisionStore() {
        @Override public void add(EventDecision decision) { decisions.add(decision); }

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

    private final ClusterFeedbackService feedback = new ClusterFeedbackService(clusterStore, decisionStore, linkStore);
    private final UserClusterService user = new UserClusterService(clusterStore, decisionStore, linkStore, feedback);

    private EventCluster given(String key, String title, String... messages) {
        EventCluster c = clusterStore.save(EventCluster.open(key, EventCluster.USER, "ada", null, title, Instant.now()));
        for (String m : messages) {
            linkStore.link(c.id(), "message", m);
        }
        return c;
    }

    @Test
    void noiseArchivesAndIsRecorded() {
        EventCluster c = given("k1", "群里的闲聊", "m1");

        EventClusterDto after = user.noise("ada", c.id(), "促销通知");

        assertThat(after.state()).isEqualTo(EventCluster.State.ARCHIVED.name());
        assertThat(decisions).extracting(EventDecision::action)
                .contains(ClusterFeedbackService.NOISE);
        assertThat(decisions.get(0).by()).isEqualTo(EventDecision.BY_HUMAN);
        assertThat(decisions.get(0).reason()).isEqualTo("促销通知");
    }

    @Test
    void reopenAndDoneMoveTheStateAndKeepTheTrail() {
        EventCluster c = given("k2", "客户投诉", "m1");

        user.reopen("ada", c.id(), null);
        user.done("ada", c.id(), "已回复");

        assertThat(clusterStore.findById(c.id()).orElseThrow().state()).isEqualTo(EventCluster.State.DONE);
        assertThat(decisions).extracting(EventDecision::action)
                .containsExactly(ClusterFeedbackService.REOPEN, ClusterFeedbackService.DONE);
    }

    @Test
    void snoozeWaitsOnTheHumanSide() {
        EventCluster c = given("k3", "报价单", "m1");

        user.snooze("ada", c.id(), 30);

        assertThat(clusterStore.findById(c.id()).orElseThrow().state()).isEqualTo(EventCluster.State.WAITING_HUMAN);
        assertThat(decisions.get(0).reason()).contains("稍后提醒");
    }

    @Test
    void mergeMovesMessagesAndArchivesTheSource() {
        EventCluster from = given("k4", "同一个需求的另一段", "m1", "m2");
        EventCluster into = given("k5", "需求主讨论", "m3");

        user.merge("ada", from.id(), into.id());

        assertThat(linkStore.targets(into.id(), "message")).containsExactly("m3", "m1", "m2");
        assertThat(linkStore.targets(from.id(), "message")).isEmpty();
        assertThat(clusterStore.findById(from.id()).orElseThrow().state()).isEqualTo(EventCluster.State.ARCHIVED);
        assertThat(clusterStore.findById(into.id()).orElseThrow().state()).isEqualTo(EventCluster.State.OPEN);
    }

    @Test
    void splitPutsTheChosenMessagesInTheirOwnCluster() {
        EventCluster c = given("k6", "混合话题", "m1", "m2");

        EventClusterDto created = user.split("ada", c.id(), List.of("m1"));

        assertThat(created.id()).isNotEqualTo(c.id());
        assertThat(linkStore.targets(created.id(), "message")).containsExactly("m1");
        assertThat(linkStore.targets(c.id(), "message")).containsExactly("m2");
        assertThat(created.title()).contains("拆分");
    }

    @Test
    void aSplitOfMessagesFromAnotherClusterIsRefused() {
        EventCluster c = given("k7", "话题", "m1");
        given("k8", "别的话题", "m9");

        assertThatThrownBy(() -> user.split("ada", c.id(), List.of("m9")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anotherPersonsClusterIsNotFound() {
        EventCluster c = given("k9", "别人的事", "m1");

        assertThatThrownBy(() -> user.get("bob", c.id()))
                .isInstanceOf(com.superagent.core.error.NotFoundException.class);
    }

    @Test
    void snoozeDefaultsToAnHourWhenGivenNothing() {
        EventCluster c = given("k10", "等一下", "m1");

        feedback.snooze("ada", c.id(), Duration.ZERO);

        assertThat(decisions.get(0).reason()).contains("稍后提醒");
    }

    @Test
    void projectEventsAreVisibleAndCorrectableByMembersOnly() {
        EventCluster project = clusterStore.save(EventCluster.open("p1", EventCluster.PROJECT, "proj-1", "proj",
                "项目里的事", Instant.now()));
        linkStore.link(project.id(), "message", "m1");
        com.superagent.core.project.ProjectAccess access =
                org.mockito.Mockito.mock(com.superagent.core.project.ProjectAccess.class);
        org.mockito.Mockito.when(access.member("proj", "ada")).thenReturn(true);
        org.mockito.Mockito.when(access.member("proj", "bob")).thenReturn(false);
        org.mockito.Mockito.when(access.member("other", "ada")).thenReturn(true);
        user.setProjects(access);

        assertThat(user.projectList("ada", "proj", null, 20)).extracting(EventClusterDto::id).containsExactly(project.id());
        assertThat(user.projectNoise("ada", "proj", project.id(), "跑题").state())
                .isEqualTo(EventCluster.State.ARCHIVED.name());
        assertThat(user.projectSnooze("ada", "proj", project.id(), 30).state())
                .isEqualTo(EventCluster.State.WAITING_HUMAN.name());
        assertThatThrownBy(() -> user.projectList("bob", "proj", null, 20))
                .isInstanceOf(com.superagent.core.error.ForbiddenException.class);
        assertThatThrownBy(() -> user.projectGet("ada", "other", project.id()))
                .isInstanceOf(com.superagent.core.error.NotFoundException.class);
    }
}
