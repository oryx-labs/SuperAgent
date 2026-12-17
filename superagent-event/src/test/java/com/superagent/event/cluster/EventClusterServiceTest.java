package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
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

/** Messages about one thing become one cluster per person (or per project); ignored messages form none. */
class EventClusterServiceTest {

    private final Clusters clusters = new Clusters();
    private final Decisions decisions = new Decisions();
    private final Links links = new Links();
    private final EventClusterService service = new EventClusterService(clusters, decisions, links);

    @Test
    void oneConversationIsOneClusterForItsOwner() {
        EventCluster first = service.observe(msg("m1", "ada", "c1", "t1", EventPriority.P1, "上线了吗"));
        EventCluster second = service.observe(msg("m2", "ada", "c1", "t1", EventPriority.P1, "还没有"));

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(clusters.byKey).hasSize(1);
        assertThat(links.targets(second.id(), "message")).containsExactly("m1", "m2");
        assertThat(decisions.byCluster(second.id(), 10)).hasSize(2);
        assertThat(second.lastMessageId()).isEqualTo("m2");
        assertThat(second.state()).isEqualTo(EventCluster.State.ACTIVE);
        assertThat(second.title()).isEqualTo("上线了吗");
    }

    @Test
    void theSameConversationIsStillTwoClustersForTwoPeople() {
        EventCluster ada = service.observe(msg("m1", "ada", "c1", null, EventPriority.P1, "hi"));
        EventCluster boss = service.observe(msg("m2", "boss", "c1", null, EventPriority.P1, "hi"));

        assertThat(ada.id()).isNotEqualTo(boss.id());
        assertThat(clusters.byKey).hasSize(2);
    }

    @Test
    void aProjectMessageBelongsToTheProject() {
        EventCluster cluster = service.observe(
                msg("m1", "ada", "c1", null, EventPriority.P1, "项目里的事").inProject("p1"));

        assertThat(cluster.scope()).isEqualTo(EventCluster.PROJECT);
        assertThat(cluster.projectId()).isEqualTo("p1");
        assertThat(cluster.clusterKey()).contains("p1");
    }

    @Test
    void ignoredMessagesFormNoClusterOrDecision() {
        assertThat(service.observe(msg("m1", "ada", "c1", null, EventPriority.IGNORE, "收到"))).isNull();
        assertThat(clusters.byKey).isEmpty();
        assertThat(decisions.rows).isEmpty();
        assertThat(links.rows).isEmpty();
    }

    @Test
    void aBlankMessageStillGetsATitle() {
        EventCluster cluster = service.observe(msg("m1", "ada", "c1", null, EventPriority.P2, " "));

        assertThat(cluster.title()).isEqualTo("[无文本消息]");
    }

    @Test
    void aConversationThatMergedOnceKeepsJoiningTheSameCluster() {
        service.setMerger(new ClusterMerger(clusters, provider(null)) {
            @Override
            public Optional<Match> target(InboxEvent e, Instant at) {
                if (e.text() != null && e.text().contains("星河项目")) {
                    return clusters.byOwner(e.owner(), 10).stream()
                            .filter(c -> c.title().contains("星河项目"))
                            .findFirst()
                            .map(c -> new Match(c, Set.of("星河项目")));
                }
                return Optional.empty();
            }
        });
        EventCluster first = service.observe(msg("m1", "ada", "c1", null, EventPriority.P1, "「星河项目」上线时间确认"));
        EventCluster merged = service.observe(msg("m2", "ada", "c2", null, EventPriority.P1, "「星河项目」这边等回复"));
        EventCluster followUp = service.observe(msg("m3", "ada", "c2", null, EventPriority.P2, "好的，明天给答复"));

        assertThat(merged.id()).isEqualTo(first.id());
        assertThat(followUp.id()).isEqualTo(first.id()); // no named thing this time: the conversation remembers
        assertThat(clusters.byKey).hasSize(1);
        assertThat(links.targets(first.id(), "alias")).containsExactly("user|ada|feishu:c2");
    }

    private static org.springframework.beans.factory.ObjectProvider<com.superagent.core.settings.SystemSettingStore>
            provider(com.superagent.core.settings.SystemSettingStore store) {
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<com.superagent.core.settings.SystemSettingStore> p =
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        org.mockito.Mockito.when(p.getIfAvailable()).thenReturn(store);
        return p;
    }

    private static InboxEvent msg(String id, String owner, String chatId, String threadId, EventPriority priority,
                                  String text) {
        Instant now = Instant.now();
        return new InboxEvent(id, owner, "feishu", "ext-" + id, chatId, "群", "group", threadId, "u1", "老板",
                text, false, "{}", priority, "rule", false, null, now, now, now);
    }

    private static final class Clusters implements EventClusterStore {
        final Map<String, EventCluster> byKey = new LinkedHashMap<>();

        @Override public Optional<EventCluster> find(String clusterKey) {
            return Optional.ofNullable(byKey.get(clusterKey));
        }

        @Override public Optional<EventCluster> findById(String id) {
            return byKey.values().stream().filter(c -> c.id().equals(id)).findFirst();
        }

        @Override public EventCluster save(EventCluster cluster) {
            byKey.put(cluster.clusterKey(), cluster);
            return cluster;
        }

        @Override public List<EventCluster> byOwner(String owner, int limit) {
            return byKey.values().stream().filter(c -> c.owner().equals(owner)).limit(limit).toList();
        }

        @Override public List<EventCluster> byProject(String projectId, int limit) {
            return byKey.values().stream().filter(c -> projectId.equals(c.projectId())).limit(limit).toList();
        }
    }

    private static final class Decisions implements EventDecisionStore {
        final List<EventDecision> rows = new ArrayList<>();

        @Override public void add(EventDecision decision) {
            rows.add(decision);
        }

        @Override public List<EventDecision> byCluster(String clusterId, int limit) {
            return rows.stream().filter(d -> d.clusterId().equals(clusterId)).limit(limit).toList();
        }
    }

    private static final class Links implements EventLinkStore {
        final Set<String> rows = new LinkedHashSet<>();

        @Override public boolean link(String clusterId, String linkType, String target) {
            return rows.add(clusterId + "|" + linkType + "|" + target);
        }

        @Override public boolean unlink(String clusterId, String linkType, String target) {
            return rows.remove(clusterId + "|" + linkType + "|" + target);
        }

        @Override public List<String> targets(String clusterId, String linkType) {
            String prefix = clusterId + "|" + linkType + "|";
            return rows.stream().filter(r -> r.startsWith(prefix))
                    .map(r -> r.substring(prefix.length())).toList();
        }

        @Override public Optional<String> clusterOf(String linkType, String target) {
            String suffix = "|" + linkType + "|" + target;
            return rows.stream().filter(r -> r.endsWith(suffix))
                    .map(r -> r.substring(0, r.indexOf('|'))).findFirst();
        }
    }
}
