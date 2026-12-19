package com.superagent.cluster;

import com.superagent.core.cluster.ClusterNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Calls a router of the cluster as a signed-in user would (docs/prd/superagent-cluster.html §13): the cluster secret
 * and the user's id and company go as headers, which the receiving router's peer filter turns into that user for
 * that one request. Used for control commands the owner router has to carry out (stopping a chat turn running there).
 */
@Service
public class ClusterPeerClient {

    private static final Logger log = LoggerFactory.getLogger(ClusterPeerClient.class);

    public static final String SECRET = "X-SuperAgent-Cluster";
    public static final String USER = "X-SuperAgent-Forwarded-User";
    public static final String COMPANY = "X-SuperAgent-Forwarded-Company";

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final ClusterNodeService nodes;
    private final String secret;
    private final boolean plainAllowed;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public ClusterPeerClient(ClusterNodeService nodes,
                             @Value("${superagent.cluster.secret:}") String secret,
                             @Value("${superagent.cluster.allow-plain:false}") boolean plainAllowed) {
        this.nodes = nodes;
        this.secret = secret;
        this.plainAllowed = plainAllowed;
    }

    /** The reachable address of an online router, without a trailing slash. */
    public Optional<String> addressOf(String nodeId) {
        return nodes.routers().stream().filter(n -> n.nodeId().equals(nodeId)).map(ClusterNode::address)
                .filter(a -> a != null && !a.isBlank()).map(a -> a.strip().replaceAll("/+$", "")).findFirst();
    }

    /**
     * POSTs {@code path} to router {@code nodeId} as {@code user} of {@code company}. False when the secret isn't
     * configured, the node is offline, its address isn't https (and plain http isn't allowed), or the call failed.
     */
    public boolean post(String nodeId, String path, String user, String company) {
        if (secret == null || secret.isBlank() || user == null || company == null) {
            return false;
        }
        Optional<String> base = addressOf(nodeId);
        if (base.isEmpty()) {
            log.warn("cluster peer {} isn't online; {} not delivered", nodeId, path);
            return false;
        }
        if (!base.get().startsWith("https://") && !plainAllowed && !loopback(base.get())) {
            log.warn("cluster peer {} isn't https and superagent.cluster.allow-plain is off; {} not delivered", base.get(),
                    path);
            return false;
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(base.get() + path)).timeout(TIMEOUT)
                .header(SECRET, secret).header(USER, user).header(COMPANY, company)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 400) {
                log.warn("cluster peer {} answered {} to {}", nodeId, response.statusCode(), path);
                return false;
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException e) {
            log.warn("cluster peer {} unreachable for {}: {}", nodeId, path, e.getMessage());
            return false;
        }
    }

    private static boolean loopback(String base) {
        String host = URI.create(base).getHost();
        return "127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host) || "[::1]".equals(host);
    }
}
