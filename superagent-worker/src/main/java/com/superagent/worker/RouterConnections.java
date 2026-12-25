package com.superagent.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.worker.gateway.AskedKeys;
import com.superagent.worker.protocol.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * This Worker's connections, one per router of the cluster (docs/prd/superagent-cluster.html §6). A run's MCP grant,
 * model-gateway token and file transfers live on the router that started it, so each connection is its own session
 * with its own HTTP base: what a run calls goes back to its router. The routers are learnt from the one given at
 * start ({@code GET /api/v1/worker/routers}) and kept up to date; a single router is the plain single-machine setup.
 */
final class RouterConnections implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RouterConnections.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String ROUTERS = "/api/v1/worker/routers";

    /** One router's connection, as this needs it ({@link WorkerClient}). */
    interface Connection {
        void start();

        void reregister(String why);

        void close();
    }

    /** One router: its connection, the session on it now, and the node it answered as (once asked). */
    static final class Link {
        final URI server;
        final WorkerHttp http;
        final Connection client;
        final AtomicReference<WorkerSession> session;
        final AskedKeys.Router router;
        volatile String node;

        Link(URI server, WorkerHttp http, Connection client, AtomicReference<WorkerSession> session) {
            this.server = server;
            this.http = http;
            this.client = client;
            this.session = session;
            this.router = m -> {
                WorkerSession s = session.get();
                if (s == null) {
                    throw new IllegalStateException("not connected to " + server);
                }
                s.sendNow(m);
            };
        }
    }

    /** Makes the connection to one router: its client, given its HTTP base and where to put its current session. */
    interface Connector {
        Connection connect(URI server, WorkerHttp http, AtomicReference<WorkerSession> session);
    }

    private final WorkerCredential credential;
    private final Connector connector;
    private final boolean plainAllowed;
    private final List<Link> links = new CopyOnWriteArrayList<>();
    private final Map<String, Link> byAuthority = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "routers");
        t.setDaemon(true);
        return t;
    });

    RouterConnections(WorkerCredential credential, Connector connector, boolean plainAllowed) {
        this.credential = credential;
        this.connector = connector;
        this.plainAllowed = plainAllowed;
    }

    /** The first router (the one given at start): its connection, which takes updates and reports registering. */
    Link primary() {
        return links.isEmpty() ? null : links.get(0);
    }

    /** Connects to {@code server} unless already connected to it; the link either way. */
    synchronized Link add(String server, boolean discovered) {
        // A discovered router is held to the same rule: https/wss unless plain was allowed for this deployment.
        URI endpoint = WorkerClient.endpoint(server, plainAllowed);
        String key = endpoint.getRawAuthority();
        Link known = byAuthority.get(key);
        if (known != null) {
            return known;
        }
        WorkerHttp http = new WorkerHttp(endpoint, credential);
        AtomicReference<WorkerSession> session = new AtomicReference<>();
        Connection client = connector.connect(endpoint, http, session);
        Link link = new Link(endpoint, http, client, session);
        links.add(link);
        byAuthority.put(key, link);
        if (discovered) {
            client.start();
            log.info("connected to the cluster's router at {}", server);
        }
        return link;
    }

    /** Asks the routers every {@code seconds} which routers the cluster has, and connects to new ones. */
    void discoverEvery(long seconds) {
        timer.scheduleWithFixedDelay(this::discover, 5, seconds, TimeUnit.SECONDS);
    }

    void discover() {
        for (Link link : List.copyOf(links)) {
            try (InputStream in = link.http.get(ROUTERS)) {
                learn(link, JSON.readTree(in));
                return; // one answer lists them all
            } catch (Exception e) {
                log.debug("asking {} for the cluster's routers: {}", link.server, e.getMessage());
            }
        }
    }

    /** {@code answer}: the answering router's node ({@code self}) and the routers it knows. */
    void learn(Link from, JsonNode answer) {
        String self = answer.path("self").asText(null);
        if (self != null && from.node == null) {
            from.node = self;
        }
        for (JsonNode r : answer.path("routers")) {
            String node = r.path("node").asText("");
            String url = r.path("url").asText("");
            if (url.isBlank() || node.isBlank() || links.stream().anyMatch(l -> node.equals(l.node))) {
                continue; // already connected to that router (maybe by another address, e.g. this machine's own)
            }
            try {
                add(url, true).node = node;
            } catch (RuntimeException e) {
                log.warn("router {} at {} can't be connected to: {}", node, url, e.getMessage());
            }
        }
    }

    /** The connections up now, for asking the routers for model keys. */
    List<AskedKeys.Router> routers() {
        List<AskedKeys.Router> out = new ArrayList<>();
        links.forEach(l -> {
            if (l.session.get() != null) {
                out.add(l.router);
            }
        });
        return out;
    }

    /** Tells every connected router; one that isn't connected is skipped. */
    void tell(Message m) {
        for (Link l : links) {
            if (l.session.get() != null) {
                try {
                    l.router.send(m);
                } catch (RuntimeException e) {
                    log.debug("not told {}: {}", l.server, e.getMessage());
                }
            }
        }
    }

    /** Processes running for any router. */
    int running() {
        int n = 0;
        for (Link l : links) {
            WorkerSession s = l.session.get();
            n += s == null ? 0 : s.running();
        }
        return n;
    }

    /** Whether any router's run uses {@code dir}. */
    boolean inUse(Path dir) {
        return links.stream().map(l -> l.session.get()).anyMatch(s -> s != null && s.inUse(dir));
    }

    List<Link> links() {
        return List.copyOf(links);
    }

    @Override
    public void close() {
        timer.shutdownNow();
        links.forEach(l -> l.client.close());
    }
}
