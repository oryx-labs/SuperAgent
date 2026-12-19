package com.superagent.cluster;

import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** A router calls another as a user: the cluster secret and the user's id and company go as headers. */
class ClusterPeerClientTest {

    private static final class Nodes implements ClusterNodeStore {
        final Map<String, ClusterNode> rows = new LinkedHashMap<>();

        @Override public void save(ClusterNode node) { rows.put(node.nodeId(), node); }

        @Override public void heartbeat(String nodeId, Instant at) { }
        @Override public void delete(String nodeId) { rows.remove(nodeId); }
        @Override public Optional<ClusterNode> find(String nodeId) { return Optional.ofNullable(rows.get(nodeId)); }
        @Override public List<ClusterNode> list() { return new ArrayList<>(rows.values()); }
    }

    @Test
    void passesTheSecretUserAndCompanyToTheOwnersRouter() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            seen.set(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                    + exchange.getRequestHeaders().getFirst(ClusterPeerClient.SECRET) + " "
                    + exchange.getRequestHeaders().getFirst(ClusterPeerClient.USER) + " "
                    + exchange.getRequestHeaders().getFirst(ClusterPeerClient.COMPANY));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            Nodes nodes = new Nodes();
            ClusterNodeService service = new ClusterNodeService(nodes, "node-a", "router+worker",
                    "http://127.0.0.1:" + port + "/", null, 5000, 15000);
            service.start();
            try {
                ClusterPeerClient client = new ClusterPeerClient(service, "s3cret", false);
                assertThat(client.post("node-a", "/api/v1/sessions/s1/stop", "alice", "acme")).isTrue();
                assertThat(seen.get()).isEqualTo("POST /api/v1/sessions/s1/stop s3cret alice acme");

                assertThat(client.post("node-gone", "/api/v1/sessions/s1/stop", "alice", "acme")).isFalse();
                assertThat(new ClusterPeerClient(service, "", false).post("node-a", "/x", "alice", "acme")).isFalse();
            } finally {
                service.close();
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void plainHttpToAnotherHostIsRefusedUnlessAllowed() {
        Nodes nodes = new Nodes();
        ClusterNodeService service = new ClusterNodeService(nodes, "node-a", "router+worker", "http://10.0.0.9:18080",
                null, 5000, 15000);
        service.start();
        try {
            ClusterPeerClient client = new ClusterPeerClient(service, "s3cret", false);
            assertThat(client.addressOf("node-a")).contains("http://10.0.0.9:18080");
            assertThat(client.post("node-a", "/x", "alice", "acme")).isFalse();
        } finally {
            service.close();
        }
    }
}
