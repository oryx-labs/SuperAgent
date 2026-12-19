package com.superagent.cluster;

import com.superagent.core.cluster.ClusterLease;
import com.superagent.core.cluster.ClusterLeaseStore;
import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Node roles, membership (register / heartbeat / expire) and cluster leases. */
class ClusterTest {

    /** A clock tests move by hand. */
    private static final class MovableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-18T10:00:00Z"));

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }

    private static final class Nodes implements ClusterNodeStore {
        final Map<String, ClusterNode> rows = new LinkedHashMap<>();

        @Override public void save(ClusterNode node) { rows.put(node.nodeId(), node); }

        @Override public void heartbeat(String nodeId, Instant at) {
            ClusterNode n = rows.get(nodeId);
            if (n != null) {
                rows.put(nodeId, new ClusterNode(n.nodeId(), n.roles(), n.address(), n.version(), n.startedAt(), at, n.draining()));
            }
        }

        @Override public void delete(String nodeId) { rows.remove(nodeId); }
        @Override public Optional<ClusterNode> find(String nodeId) { return Optional.ofNullable(rows.get(nodeId)); }
        @Override public List<ClusterNode> list() { return new ArrayList<>(rows.values()); }
    }

    private static final class Leases implements ClusterLeaseStore {
        final Map<String, ClusterLease> rows = new LinkedHashMap<>();

        @Override
        public long acquire(String key, String owner, Instant now, Instant expiresAt) {
            ClusterLease l = rows.get(key);
            if (l != null && !l.expiresAt().equals(now) && l.expiresAt().isAfter(now) && !l.owner().equals(owner)) {
                return 0;
            }
            long version = l == null ? 1 : l.owner().equals(owner) ? l.version() : l.version() + 1;
            rows.put(key, new ClusterLease(key, owner, version, expiresAt, now));
            return version;
        }

        @Override
        public boolean renew(String key, String owner, long version, Instant now, Instant expiresAt) {
            ClusterLease l = rows.get(key);
            if (l == null || !l.owner().equals(owner) || l.version() != version || !l.expiresAt().isAfter(now)) {
                return false;
            }
            rows.put(key, new ClusterLease(key, owner, version, expiresAt, now));
            return true;
        }

        @Override
        public boolean release(String key, String owner, long version, Instant now) {
            ClusterLease l = rows.get(key);
            if (l == null || !l.owner().equals(owner) || l.version() != version || !l.expiresAt().isAfter(now)) {
                return false;
            }
            rows.put(key, new ClusterLease(key, owner, version, now, now));
            return true;
        }

        @Override
        public boolean owns(String key, String owner, long version, Instant now) {
            ClusterLease l = rows.get(key);
            return l != null && l.owner().equals(owner) && l.version() == version && l.expiresAt().isAfter(now);
        }

        @Override public Optional<ClusterLease> find(String key) { return Optional.ofNullable(rows.get(key)); }
        @Override public List<ClusterLease> list() { return rows.values().stream().sorted(Comparator.comparing(ClusterLease::leaseKey)).toList(); }
    }

    @Test
    void rolesParseFromTheConfigValues() {
        assertThat(NodeRole.parse(null)).isEqualTo(NodeRole.ROUTER_WORKER);
        assertThat(NodeRole.parse("")).isEqualTo(NodeRole.ROUTER_WORKER);
        assertThat(NodeRole.parse("router")).isEqualTo(NodeRole.ROUTER);
        assertThat(NodeRole.parse("worker")).isEqualTo(NodeRole.WORKER);
        assertThat(NodeRole.parse("router+worker")).isEqualTo(NodeRole.ROUTER_WORKER);
        assertThat(NodeRole.parse("ROUTER, worker")).isEqualTo(NodeRole.ROUTER_WORKER);
        assertThat(NodeRole.ROUTER.wire()).isEqualTo("router");
        assertThat(NodeRole.WORKER.wire()).isEqualTo("worker");
        assertThat(NodeRole.ROUTER_WORKER.wire()).isEqualTo("router,worker");
        assertThatThrownBy(() -> NodeRole.parse("gateway")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNodeRegistersHeartbeatsAndLeaves() {
        MovableClock clock = new MovableClock();
        Nodes store = new Nodes();
        ClusterNodeService node = new ClusterNodeService(store, "r1", NodeRole.ROUTER_WORKER,
                "http://10.0.0.1:18080", "1.0", Duration.ofSeconds(5), Duration.ofSeconds(15), clock);

        node.start();
        assertThat(store.find("r1")).get().satisfies(n -> {
            assertThat(n.roles()).isEqualTo("router,worker");
            assertThat(n.router()).isTrue();
            assertThat(n.worker()).isTrue();
            assertThat(n.address()).isEqualTo("http://10.0.0.1:18080");
            assertThat(n.startedAt()).isEqualTo(clock.instant());
            assertThat(n.lastSeenAt()).isEqualTo(clock.instant());
        });

        // Another router and a worker-only node join.
        store.save(new ClusterNode("r2", "router", "http://10.0.0.2:18080", "1.0", clock.instant(), clock.instant(), false));
        store.save(new ClusterNode("w1", "worker", null, "1.0", clock.instant(), clock.instant(), false));
        assertThat(node.members()).extracting(ClusterNode::nodeId).containsExactlyInAnyOrder("r1", "r2", "w1");
        assertThat(node.routers()).extracting(ClusterNode::nodeId).containsExactlyInAnyOrder("r1", "r2");

        // A stale heartbeat drops the node out of the membership and from the router list.
        clock.now.set(clock.instant().plusSeconds(10));
        store.heartbeat("r1", clock.instant());
        assertThat(node.members()).extracting(ClusterNode::nodeId).containsExactlyInAnyOrder("r1", "r2", "w1"); // still within 15s
        clock.now.set(clock.instant().plusSeconds(10));
        assertThat(node.members()).extracting(ClusterNode::nodeId).containsExactly("r1");
        assertThat(node.routers()).extracting(ClusterNode::nodeId).containsExactly("r1");

        // Stopping drains the node first: its row says so, no new work is taken, and what runs here finishes.
        node.stop();
        assertThat(node.draining()).isTrue();
        assertThat(node.isRunning()).isTrue();
        assertThat(store.find("r1")).get().satisfies(n -> assertThat(n.draining()).isTrue());

        node.close();
        assertThat(store.find("r1")).isEmpty();
    }

    @Test
    void aClusterJobRunsOnTheHolderUntilItStops() {
        MovableClock clock = new MovableClock();
        Leases store = new Leases();
        ClusterJobService a = new ClusterJobService(new ClusterLeaseService(store, "a", Duration.ofSeconds(30), clock));
        ClusterJobService b = new ClusterJobService(new ClusterLeaseService(store, "b", Duration.ofSeconds(30), clock));
        java.util.concurrent.atomic.AtomicInteger onA = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger onB = new java.util.concurrent.atomic.AtomicInteger();

        // Both nodes tick every 10s; only the holder runs, and it keeps the lease while it ticks.
        for (int tick = 0; tick < 5; tick++) {
            a.runIfHeld("job:notify-detectors", Duration.ofSeconds(60), onA::incrementAndGet);
            b.runIfHeld("job:notify-detectors", Duration.ofSeconds(60), onB::incrementAndGet);
            clock.now.set(clock.instant().plusSeconds(10));
        }
        assertThat(onA).hasValue(5);
        assertThat(onB).hasValue(0);
        long version = store.find("job:notify-detectors").orElseThrow().version();
        assertThat(version).as("re-taking keeps the fencing version").isEqualTo(1);

        // A stops ticking (died): after the hold runs out, B takes over with the next version.
        clock.now.set(clock.instant().plusSeconds(61));
        assertThat(b.runIfHeld("job:notify-detectors", Duration.ofSeconds(60), onB::incrementAndGet)).isTrue();
        assertThat(store.find("job:notify-detectors").orElseThrow().version()).isEqualTo(2);
        assertThat(a.runIfHeld("job:notify-detectors", Duration.ofSeconds(60), onA::incrementAndGet)).isFalse();
    }

    @Test
    void oneNodeHoldsTheLeaseAndAnotherTakesOverWhenItExpires() {
        MovableClock clock = new MovableClock();
        Leases store = new Leases();
        ClusterLeaseService a = new ClusterLeaseService(store, "a", Duration.ofSeconds(30), clock);
        ClusterLeaseService b = new ClusterLeaseService(store, "b", Duration.ofSeconds(30), clock);

        long v = a.acquire("job:scheduler");
        assertThat(v).isEqualTo(1);
        assertThat(b.acquire("job:scheduler")).as("a still holds it").isZero();
        assertThat(a.owns("job:scheduler", v)).isTrue();
        assertThat(b.owns("job:scheduler", v)).isFalse();

        clock.now.set(clock.instant().plusSeconds(20));
        assertThat(a.renew("job:scheduler", v)).isTrue();
        assertThat(a.renew("job:scheduler", v + 1)).as("wrong version").isFalse();

        clock.now.set(clock.instant().plusSeconds(40));
        assertThat(a.owns("job:scheduler", v)).isFalse();
        long vb = b.acquire("job:scheduler");
        assertThat(vb).isEqualTo(2);
        assertThat(a.renew("job:scheduler", v)).as("stale holder can't renew").isFalse();
        assertThat(a.owns("job:scheduler", v)).isFalse();

        assertThat(b.release("job:scheduler", vb)).isTrue();
        assertThat(a.acquire("job:scheduler")).isEqualTo(3);
    }
}
