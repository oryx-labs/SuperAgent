package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.settings.SystemSettingStore;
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

/** Old clusters, with their decisions and links, are removed after the retention window — unless it is 0. */
class ClusterRetentionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-05T02:00:00Z");

    private final Map<String, EventCluster> clusters = new LinkedHashMap<>();
    private final List<String> decisions = new ArrayList<>();
    private final List<String> links = new ArrayList<>();
    private final Map<String, String> settings = new HashMap<>();

    private final EventClusterStore clusterStore = new EventClusterStore() {
        @Override public Optional<EventCluster> find(String key) { return Optional.empty(); }
        @Override public Optional<EventCluster> findById(String id) { return Optional.ofNullable(clusters.get(id)); }
        @Override public EventCluster save(EventCluster c) { clusters.put(c.id(), c); return c; }
        @Override public List<EventCluster> byOwner(String owner, int limit) { return List.copyOf(clusters.values()); }
        @Override public List<EventCluster> byProject(String projectId, int limit) { return List.of(); }
        @Override public List<EventCluster> oldBefore(Instant cutoff, int limit) {
            return clusters.values().stream().filter(c -> c.lastActivityAt().isBefore(cutoff)).limit(limit).toList();
        }
        @Override public boolean delete(String id) { return clusters.remove(id) != null; }
    };

    private final EventDecisionStore decisionStore = new EventDecisionStore() {
        @Override public void add(com.superagent.core.inbox.EventDecision d) { }
        @Override public List<com.superagent.core.inbox.EventDecision> byCluster(String id, int limit) { return List.of(); }
        @Override public int deleteByCluster(String id) { decisions.add(id); return 1; }
    };

    private final EventLinkStore linkStore = new EventLinkStore() {
        @Override public boolean link(String c, String t, String target) { return false; }
        @Override public boolean unlink(String c, String t, String target) { return false; }
        @Override public List<String> targets(String c, String t) { return List.of(); }
        @Override public int deleteByCluster(String id) { links.add(id); return 1; }
    };

    private final SystemSettingStore settingStore = new SystemSettingStore() {
        @Override public Map<String, String> all() { return settings; }
        @Override public void put(String key, String value) { settings.put(key, value); }
    };

    private final ClusterRetentionService retention =
            new ClusterRetentionService(clusterStore, decisionStore, linkStore);

    {
        retention.setSettings(settingStore);
    }

    private EventCluster given(String key, Duration age) {
        EventCluster c = EventCluster.open(key, EventCluster.USER, "ada", null, "话题", NOW.minus(age));
        return clusterStore.save(c);
    }

    @Test
    void clustersPastTheWindowGoWithTheirDecisionsAndLinks() {
        EventCluster old = given("old", Duration.ofDays(200));
        EventCluster fresh = given("fresh", Duration.ofDays(10));

        int removed = retention.purge(NOW);

        assertThat(removed).isEqualTo(1);
        assertThat(clusters).containsOnlyKeys(fresh.id());
        assertThat(decisions).containsExactly(old.id());
        assertThat(links).containsExactly(old.id());
    }

    @Test
    void zeroKeepsEverythingForever() {
        settings.put(com.superagent.core.inbox.InboxSettings.CLUSTER_RETENTION_DAYS, "0");
        given("old", Duration.ofDays(400));

        assertThat(retention.purge(NOW)).isZero();
        assertThat(clusters).hasSize(1);
    }

    @Test
    void aShorterWindowIsHonoured() {
        settings.put(com.superagent.core.inbox.InboxSettings.CLUSTER_RETENTION_DAYS, "30");
        given("d40", Duration.ofDays(40));
        given("d10", Duration.ofDays(10));

        assertThat(retention.purge(NOW)).isEqualTo(1);
    }
}
