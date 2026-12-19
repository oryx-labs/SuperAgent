package com.superagent.storage.jdbc;

import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import com.superagent.core.cluster.ClusterLeaseStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** Nodes register and heartbeat; one node holds a cluster-wide lease until it expires or releases it. */
class ClusterStoreTest {

    private final ClusterNodeStore nodes = new PgClusterNodeStore(PgTestDb.fresh("cluster-nodes"));
    private final ClusterLeaseStore leases = new PgClusterLeaseStore(PgTestDb.fresh("cluster-leases"));
    private final Instant now = Instant.parse("2026-12-18T10:00:00Z");

    @Test
    void nodesRegisterHeartbeatAndLeave() {
        nodes.save(new ClusterNode("n1", ClusterNode.BOTH, "http://10.0.0.1:18080", "1.0", now, now, false));
        nodes.save(new ClusterNode("n2", ClusterNode.WORKER, null, "1.0", now, now, false));

        nodes.heartbeat("n1", now.plusSeconds(5));

        assertThat(nodes.find("n1")).get().satisfies(n -> {
            assertThat(n.roles()).isEqualTo("router,worker");
            assertThat(n.router()).isTrue();
            assertThat(n.worker()).isTrue();
            assertThat(n.address()).isEqualTo("http://10.0.0.1:18080");
            assertThat(n.lastSeenAt()).isEqualTo(now.plusSeconds(5));
        });
        assertThat(nodes.find("n2")).get().satisfies(n -> {
            assertThat(n.router()).isFalse();
            assertThat(n.worker()).isTrue();
        });
        assertThat(nodes.list()).extracting(ClusterNode::nodeId).containsExactlyInAnyOrder("n1", "n2");

        // A restarted node replaces its row (new start time).
        nodes.save(new ClusterNode("n1", "router", "http://10.0.0.1:18080", "1.1", now.plusSeconds(60),
                now.plusSeconds(60), true));
        assertThat(nodes.find("n1")).get().satisfies(n -> {
            assertThat(n.roles()).isEqualTo("router");
            assertThat(n.startedAt()).isEqualTo(now.plusSeconds(60));
            assertThat(n.draining()).isTrue();
        });

        nodes.delete("n2");
        assertThat(nodes.find("n2")).isEmpty();
        assertThat(nodes.list()).extracting(ClusterNode::nodeId).containsExactly("n1");
    }

    @Test
    void oneNodeHoldsALeaseUntilItExpiresOrReleases() {
        assertThat(leases.acquire("job:task-scheduler", "a", now, now.plusSeconds(30))).isEqualTo(1);
        assertThat(leases.acquire("job:task-scheduler", "b", now, now.plusSeconds(30))).as("still held").isZero();
        assertThat(leases.owns("job:task-scheduler", "a", 1, now)).isTrue();
        assertThat(leases.owns("job:task-scheduler", "b", 1, now)).isFalse();
        assertThat(leases.find("job:task-scheduler")).get().satisfies(l -> {
            assertThat(l.owner()).isEqualTo("a");
            assertThat(l.version()).isEqualTo(1);
        });

        // Renewing with the right version extends it; with a stale version it doesn't.
        assertThat(leases.renew("job:task-scheduler", "a", 1, now.plusSeconds(10), now.plusSeconds(60))).isTrue();
        assertThat(leases.renew("job:task-scheduler", "a", 0, now.plusSeconds(10), now.plusSeconds(60))).isFalse();
        assertThat(leases.owns("job:task-scheduler", "a", 1, now.plusSeconds(50))).isTrue();

        // After expiry another node takes over with the next fencing version.
        assertThat(leases.acquire("job:task-scheduler", "b", now.plusSeconds(70), now.plusSeconds(100)))
                .isEqualTo(2);
        assertThat(leases.owns("job:task-scheduler", "a", 1, now.plusSeconds(70))).isFalse();
        assertThat(leases.owns("job:task-scheduler", "b", 2, now.plusSeconds(70))).isTrue();

        // Release frees it for the next acquirer; the version keeps counting up so an old holder's never matches.
        assertThat(leases.release("job:task-scheduler", "b", 2, now.plusSeconds(75))).isTrue();
        assertThat(leases.release("job:task-scheduler", "b", 2, now.plusSeconds(75))).isFalse();
        assertThat(leases.owns("job:task-scheduler", "b", 2, now.plusSeconds(75))).isFalse();
        assertThat(leases.renew("job:task-scheduler", "b", 2, now.plusSeconds(75), now.plusSeconds(200)))
                .as("a released lease can't be renewed back").isFalse();
        assertThat(leases.acquire("job:task-scheduler", "a", now.plusSeconds(80), now.plusSeconds(110)))
                .isEqualTo(3);
    }
}
