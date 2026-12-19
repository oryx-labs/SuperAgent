package com.superagent.web.cluster;

import com.superagent.api.cluster.ClusterDto;
import com.superagent.cluster.ClusterNodeService;
import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The cluster page's data: this node and every node with its online state. */
class ClusterControllerTest {

    private static final class Nodes implements ClusterNodeStore {
        final Map<String, ClusterNode> rows = new LinkedHashMap<>();

        @Override public void save(ClusterNode node) { rows.put(node.nodeId(), node); }
        @Override public void heartbeat(String nodeId, Instant at) { }
        @Override public void delete(String nodeId) { rows.remove(nodeId); }
        @Override public Optional<ClusterNode> find(String nodeId) { return Optional.ofNullable(rows.get(nodeId)); }
        @Override public List<ClusterNode> list() { return new ArrayList<>(rows.values()); }
    }

    @Test
    void showsTheNodes() {
        Nodes store = new Nodes();
        store.save(new ClusterNode("node-b", "router", "http://10.0.0.2:18080", "1.0",
                Instant.now().minusSeconds(120), Instant.now(), false));
        store.save(new ClusterNode("node-old", "worker", null, "1.0",
                Instant.now().minusSeconds(3600), Instant.now().minusSeconds(3600), false));
        ClusterNodeService nodes = new ClusterNodeService(store, "node-a", "router+worker",
                "http://10.0.0.1:18080", "1.0", 5000, 15000);
        nodes.start();
        try {
            ClusterController controller = new ClusterController(nodes);
            // Any company admin sees the nodes without node addresses; the platform operator sees them too.
            TenantContext.run("acme", () -> {
                ClusterDto acme = controller.view().data();
                assertThat(acme.address()).isNull();
                assertThat(acme.nodes()).extracting(ClusterDto.Node::nodeId)
                        .containsExactly("node-a", "node-b", "node-old");
                assertThat(acme.nodes()).allSatisfy(n -> assertThat(n.address()).isNull());
            });
            TenantContext.set(Company.DEFAULT_ID);
            ClusterDto before = controller.view().data();
            assertThat(before.nodeId()).isEqualTo("node-a");
            assertThat(before.role()).isEqualTo("router,worker");
            assertThat(before.draining()).isFalse();
            assertThat(before.nodes()).filteredOn(ClusterDto.Node::current).singleElement()
                    .satisfies(n -> assertThat(n.address()).isEqualTo("http://10.0.0.1:18080"));
            assertThat(before.nodes()).extracting(ClusterDto.Node::nodeId)
                    .containsExactly("node-a", "node-b", "node-old");
            assertThat(before.nodes()).filteredOn(ClusterDto.Node::current).singleElement()
                    .satisfies(n -> assertThat(n.online()).isTrue());
            assertThat(before.nodes()).filteredOn(n -> n.nodeId().equals("node-old")).singleElement()
                    .satisfies(n -> assertThat(n.online()).isFalse());

        } finally {
            TenantContext.clear();
            nodes.close();
        }
    }
}
