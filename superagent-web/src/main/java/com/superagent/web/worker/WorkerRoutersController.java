package com.superagent.web.worker;

import com.superagent.api.ApiPaths;
import com.superagent.cluster.ClusterNodeService;
import com.superagent.worker.hub.WorkerService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * The cluster's routers, for a Worker to connect to each one (docs/prd/superagent-cluster.html §6): a run's MCP grant,
 * model-gateway token and file transfers live on the router that started it, so the Worker keeps a connection to
 * every router. Only for a connected Worker (its credential or the cluster secret); a personal Worker gets none.
 */
@RestController
public class WorkerRoutersController {

    /** What a Worker is told: the answering router's node, and every online router it can be reached at. */
    public record Routers(String self, List<Map<String, String>> routers) {
    }

    private final WorkerService workers;
    private final ClusterNodeService nodes;

    public WorkerRoutersController(WorkerService workers, ClusterNodeService nodes) {
        this.workers = workers;
        this.nodes = nodes;
    }

    @GetMapping(ApiPaths.WORKER_ROUTERS)
    public Routers routers(@RequestHeader(value = "Authorization", required = false) String auth,
                           HttpServletResponse response) {
        var caller = auth != null && auth.startsWith("Bearer ") ? workers.authenticate(auth.substring(7).strip())
                : java.util.Optional.<WorkerService.Caller>empty();
        if (caller.isEmpty() || caller.get().registering()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return null;
        }
        if (caller.get().known().personal()) {
            return new Routers(nodes.nodeId(), List.of()); // an employee's computer stays on the router it was given
        }
        List<Map<String, String>> out = nodes.routers().stream()
                .filter(n -> n.address() != null && !n.address().isBlank())
                .map(n -> Map.of("node", n.nodeId(), "url", n.address()))
                .toList();
        return new Routers(nodes.nodeId(), out);
    }
}
