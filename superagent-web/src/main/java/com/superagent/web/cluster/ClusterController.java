package com.superagent.web.cluster;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.cluster.ClusterDto;
import com.superagent.cluster.ClusterNodeService;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;

/**
 * The cluster's nodes. Admin-only (under /admin, see SecurityConfig): any company's admins see the deployment's nodes
 * without node addresses; only the platform operator's admins see addresses. A node drains itself automatically when
 * it stops (see {@link ClusterNodeService}).
 */
@RestController("clusterNodeController")
public class ClusterController {

    private final ClusterNodeService nodes;

    public ClusterController(ClusterNodeService nodes) {
        this.nodes = nodes;
    }

    @GetMapping(ApiPaths.CLUSTER)
    public ApiResponse<ClusterDto> view() {
        boolean operator = operator();
        List<ClusterDto.Node> all = nodes.all().stream()
                .map(n -> new ClusterDto.Node(n.nodeId(), n.roles(), operator ? n.address() : null, n.version(),
                        n.startedAt(), n.lastSeenAt(), nodes.online(n), n.nodeId().equals(nodes.nodeId()), n.draining()))
                .sorted(Comparator.comparing(ClusterDto.Node::nodeId)).toList();
        return ApiResponse.ok(new ClusterDto(nodes.nodeId(), nodes.role().wire(), operator ? nodes.address() : null,
                nodes.draining(), all));
    }

    private static boolean operator() {
        return Company.DEFAULT_ID.equals(TenantContext.require());
    }
}
