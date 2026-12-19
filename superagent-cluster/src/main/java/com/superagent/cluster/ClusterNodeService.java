package com.superagent.cluster;

import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * This node in the deployment's membership: registers itself in {@code cluster_node} on start, heartbeats while it
 * runs, removes its row on a clean stop. Members whose heartbeat is older than the timeout are offline.
 *
 * <p>Stopping is a drain: the node stops taking new work and stops renewing its cluster job leases (other routers
 * take them over when they expire), while what it runs now finishes. It stops first, before chats and tasks wind
 * down; its row goes at the end.
 */
@Service
public class ClusterNodeService implements SmartLifecycle, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ClusterNodeService.class);

    private final ClusterNodeStore store;
    private final String nodeId;
    private final NodeRole role;
    private final String address;
    private final String version;
    private final Duration heartbeatEvery;
    private final Duration timeout;
    private final Clock clock;
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "cluster-heartbeat");
        t.setDaemon(true);
        return t;
    });
    private volatile Instant startedAt;
    private volatile boolean running;
    private volatile boolean draining;

    @Autowired
    public ClusterNodeService(ClusterNodeStore store,
                              @Value("${superagent.node.id:}") String nodeId,
                              @Value("${superagent.node.role:router+worker}") String role,
                              @Value("${superagent.node.advertise-url:}") String address,
                              @Value("${superagent.node.version:}") String version,
                              @Value("${superagent.cluster.heartbeat-ms:5000}") long heartbeatMs,
                              @Value("${superagent.cluster.node-timeout-ms:15000}") long timeoutMs) {
        this(store, nodeId == null || nodeId.isBlank() ? defaultNodeId() : nodeId.strip(), NodeRole.parse(role),
                address == null || address.isBlank() ? null : address.strip(), version == null || version.isBlank()
                        ? null : version.strip(), Duration.ofMillis(Math.max(500, heartbeatMs)),
                Duration.ofMillis(Math.max(1500, timeoutMs)), Clock.systemUTC());
    }

    /** Tests: explicit id, role and clock. */
    ClusterNodeService(ClusterNodeStore store, String nodeId, NodeRole role, String address, String version,
                       Duration heartbeatEvery, Duration timeout, Clock clock) {
        this.store = store;
        this.nodeId = nodeId;
        this.role = role;
        this.address = address;
        this.version = version;
        this.heartbeatEvery = heartbeatEvery;
        this.timeout = timeout;
        this.clock = clock;
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        draining = false; // a restarted node takes work again
        startedAt = clock.instant();
        store.save(new ClusterNode(nodeId, role.wire(), address, version, startedAt, startedAt, false));
        long every = heartbeatEvery.toMillis();
        ticker.scheduleWithFixedDelay(this::beat, every, every, TimeUnit.MILLISECONDS);
        log.info("node {} joined the cluster as {}", nodeId, role.wire());
    }

    private void beat() {
        try {
            store.heartbeat(nodeId, clock.instant());
        } catch (RuntimeException e) {
            log.warn("cluster heartbeat failed: {}", e.getMessage());
        }
    }

    /** Shutdown begins here: refuse new work and let the leases run out, while what is running finishes. */
    @Override
    public void stop() {
        if (!running || draining) {
            return;
        }
        draining = true;
        try {
            store.save(new ClusterNode(nodeId, role.wire(), address, version, startedAt, clock.instant(), true));
        } catch (RuntimeException e) {
            log.warn("could not mark node {} draining: {}", nodeId, e.getMessage());
        }
        log.info("node {} is draining for shutdown", nodeId);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** First to stop: nothing new starts here while chats and tasks finish. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }

    @PreDestroy
    @Override
    public void close() {
        if (!running) {
            return;
        }
        running = false;
        ticker.shutdownNow();
        try {
            store.delete(nodeId);
        } catch (RuntimeException e) {
            log.warn("could not remove node {} from the cluster: {}", nodeId, e.getMessage());
        }
    }

    public String nodeId() {
        return nodeId;
    }

    public NodeRole role() {
        return role;
    }

    /** The node's reachable address ({@code advertise-url}); null when it has none (a worker-only node). */
    public String address() {
        return address;
    }

    /** Nodes whose heartbeat is still within the timeout, this one included. */
    public List<ClusterNode> members() {
        Instant cutoff = clock.instant().minus(timeout);
        return store.list().stream().filter(n -> n.lastSeenAt() != null && !n.lastSeenAt().isBefore(cutoff)).toList();
    }

    /** The online routers (nodes that serve the control plane). */
    public List<ClusterNode> routers() {
        return members().stream().filter(ClusterNode::router).toList();
    }

    /** Every node that ever registered and didn't leave cleanly, online or not (the cluster page). */
    public List<ClusterNode> all() {
        return store.list();
    }

    /** Whether the node's heartbeat is still within the timeout. */
    public boolean online(ClusterNode node) {
        return node.lastSeenAt() != null && !node.lastSeenAt().isBefore(clock.instant().minus(timeout));
    }

    /** This node is draining (shutting down): it takes no new work and lets its leases run out. */
    public boolean draining() {
        return draining;
    }

    static String defaultNodeId() {
        try {
            String host = InetAddress.getLocalHost().getHostName();
            return host == null || host.isBlank() ? "node" : host;
        } catch (Exception e) {
            return "node";
        }
    }
}
