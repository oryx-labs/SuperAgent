package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.inbox.InboxSettings;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Keeps event clusters from growing forever: clusters (with their decisions and links) untouched for the company's
 * retention window (default 180 days) are removed. The raw messages have their own, shorter retention; 0 keeps
 * clusters forever. Runs in small batches so a big backlog never holds up the inbox.
 */
@Service
public class ClusterRetentionService {

    static final int BATCH = 500;
    static final int DEFAULT_DAYS = InboxSettings.DEFAULT_CLUSTER_RETENTION_DAYS;

    /** Deploy default when the company has not saved its own window. */
    @org.springframework.beans.factory.annotation.Value("${superagent.inbox.cluster-retention-days:180}")
    private int defaultDays = DEFAULT_DAYS;

    private final EventClusterStore clusters;
    private final EventDecisionStore decisions;
    private final EventLinkStore links;
    private com.superagent.core.settings.SystemSettingStore settings; // null: the default applies

    public ClusterRetentionService(EventClusterStore clusters, EventDecisionStore decisions, EventLinkStore links) {
        this.clusters = clusters;
        this.decisions = decisions;
        this.links = links;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSettings(com.superagent.core.settings.SystemSettingStore settings) {
        this.settings = settings;
    }

    /** How many days clusters are kept for this company; 0 means forever. */
    int retentionDays() {
        int days = settings == null ? defaultDays
                : InboxSettings.clusterRetentionDays(settings.all(), defaultDays);
        return Math.max(0, days);
    }

    /** Removes clusters whose last activity is older than the window; returns how many went. */
    public int purge(Instant now) {
        int days = retentionDays();
        if (days <= 0) {
            return 0;
        }
        Instant cutoff = now.minus(Duration.ofDays(days));
        List<EventCluster> old = clusters.oldBefore(cutoff, BATCH);
        int removed = 0;
        for (EventCluster cluster : old) {
            links.deleteByCluster(cluster.id());
            decisions.deleteByCluster(cluster.id());
            if (clusters.delete(cluster.id())) {
                removed++;
            }
        }
        return removed;
    }
}
