package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.settings.SystemSettingStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A message from a new conversation joins the cluster about the same named thing, inside the window. */
class ClusterMergerTest {

    private final List<EventCluster> clusters = new ArrayList<>();
    private final Map<String, String> settings = new java.util.HashMap<>();

    private ClusterMerger merger() {
        EventClusterStore store = mock(EventClusterStore.class);
        when(store.byOwner(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenAnswer(i -> clusters);
        when(store.byProject(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenAnswer(i -> clusters);
        SystemSettingStore values = mock(SystemSettingStore.class);
        when(values.all()).thenReturn(settings);
        @SuppressWarnings("unchecked")
        ObjectProvider<SystemSettingStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(values);
        return new ClusterMerger(store, provider);
    }

    @Test
    void theSameQuotedNameInAnotherConversationIsTheSameThing() {
        clusters.add(cluster("「星河项目」上线时间确认", Duration.ofHours(2)));

        Optional<ClusterMerger.Match> match = merger().target(event("星河项目今天能上线吗？「星河项目」这边等回复"),
                Instant.now());

        assertThat(match).isPresent();
        assertThat(match.get().shared()).containsExactly("星河项目");
    }

    @Test
    void anEnglishNameOrIdentifierCountsToo() {
        clusters.add(cluster("Order-4821 已下单，等发货", Duration.ofDays(1)));

        Optional<ClusterMerger.Match> match = merger().target(event("请问 Order-4821 什么时候发"), Instant.now());

        assertThat(match).isPresent();
        assertThat(match.get().shared()).contains("order-4821");
    }

    @Test
    void nothingShareableMeansNoMerge() {
        clusters.add(cluster("「星河项目」上线时间确认", Duration.ofHours(2)));

        assertThat(merger().target(event("今天的午饭吃什么"), Instant.now())).isEmpty();
        assertThat(merger().target(event("这个方案下午再聊"), Instant.now())).isEmpty();
    }

    @Test
    void onlyRecentClustersAreConsidered() {
        clusters.add(cluster("「星河项目」上线时间确认", Duration.ofDays(30)));

        assertThat(merger().target(event("「星河项目」这边等回复"), Instant.now())).isEmpty();
    }

    @Test
    void turnedOffOrClosedClustersAreNotMergedInto() {
        EventCluster closed = cluster("「星河项目」上线时间确认", Duration.ofHours(2))
                .withState(EventCluster.State.DONE, Instant.now());
        clusters.add(closed);
        assertThat(merger().target(event("「星河项目」这边等回复"), Instant.now())).isEmpty();

        clusters.clear();
        clusters.add(cluster("「星河项目」上线时间确认", Duration.ofHours(2)));
        settings.put(com.superagent.core.inbox.InboxSettings.SEMANTIC_MERGE, "false");
        assertThat(merger().target(event("「星河项目」这边等回复"), Instant.now())).isEmpty();
    }

    @Test
    void termsAreQuotedNamesMentionsEnglishAndIdentifiers() {
        assertThat(ClusterMerger.terms("@张三 「后台」 ACME-12 https://example.com"))
                .containsExactlyInAnyOrder("张三", "后台", "acme-12");
        assertThat(ClusterMerger.terms("")).isEmpty();
    }

    private static EventCluster cluster(String title, Duration age) {
        Instant at = Instant.now().minus(age);
        return EventCluster.open("k-" + title, EventCluster.USER, "u1", null, title, at)
                .withState(EventCluster.State.ACTIVE, at).touched("m1", at);
    }

    private static InboxEvent event(String text) {
        Instant now = Instant.now();
        return new InboxEvent("e1", "u1", "feishu", "x1", "c1", "群", "group", null, "s1", "李四", text,
                false, "{}", EventPriority.P1, "重要", false, null, now, now, now);
    }
}
