package com.superagent.worker.hub;

import com.superagent.worker.remote.WorkerLink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The Workers connected now, by id: one connection each (a newer one replaces the older). A Worker's link
 * outlives a connection: after a drop (or three missed heartbeats) what runs on it waits {@link #GRACE_SECONDS} for it
 * to connect again and resume; only then does it end as lost. Revoking ends it at once.
 */
@Component
public class WorkerRegistry implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(WorkerRegistry.class);

    static final int HEARTBEAT_SECONDS = 10;
    static final int GRACE_SECONDS = 300;

    private com.superagent.core.observability.SpanRecorder observability; // null in tests / when disabled

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setObservability(com.superagent.core.observability.SpanRecorder observability) {
        this.observability = observability;
    }

    private final Map<String, WorkerConnection> online = new ConcurrentHashMap<>();
    private final Map<String, WorkerLink> links = new ConcurrentHashMap<>();
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "worker-heartbeats");
        t.setDaemon(true);
        return t;
    });
    private final Duration silence;
    private final Duration grace;

    public WorkerRegistry() {
        this(Duration.ofSeconds(3L * HEARTBEAT_SECONDS), Duration.ofSeconds(GRACE_SECONDS));
    }

    WorkerRegistry(Duration silence) {
        this(silence, Duration.ofSeconds(GRACE_SECONDS));
    }

    /** Tests: a short silence and grace. */
    WorkerRegistry(Duration silence, Duration grace) {
        this.silence = silence;
        this.grace = grace;
        long every = Math.max(1, silence.toMillis() / 3);
        sweeper.scheduleWithFixedDelay(this::sweep, every, every, TimeUnit.MILLISECONDS);
    }

    private final java.util.List<java.util.function.BiConsumer<WorkerLink, java.time.Instant>> returns =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** {@code r} hears of each known Worker that connects again: its link, and when it was last seen before. */
    public void onReturn(java.util.function.BiConsumer<WorkerLink, java.time.Instant> r) {
        returns.add(r);
    }

    void returned(WorkerLink link, java.time.Instant seenBefore) {
        returns.forEach(r -> r.accept(link, seenBefore));
    }

    private final java.util.List<Runnable> onlineListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Called after a Worker registers or reconnects, so pending work need not wait for a polling sweep. */
    public void onOnline(Runnable listener) {
        onlineListeners.add(listener);
    }

    void attach(WorkerConnection c) {
        workerSpan(c.worker(), "worker.online");
        WorkerConnection before = online.put(c.workerId(), c);
        if (before != null && before != c) {
            log.info("Worker {} connected again: closing its previous connection", c.workerId());
            before.close();
        }
        onlineListeners.forEach(listener -> {
            try { listener.run(); } catch (RuntimeException e) { log.warn("Worker online listener failed", e); }
        });
    }

    private volatile WorkerLink.Asks asks; // null in tests: what a Worker asks goes unanswered

    /** Looked up when asked, not at start: the gateway needs the keys, which need the model checks, which need this. */
    @org.springframework.beans.factory.annotation.Autowired
    void setGateway(org.springframework.beans.factory.ObjectProvider<com.superagent.core.gateway.WorkerGateway> gateway,
                    org.springframework.beans.factory.ObjectProvider<com.superagent.core.worker.WorkerStore> workers) {
        this.asks = (worker, ask) -> {
            com.superagent.core.gateway.WorkerGateway g = gateway.getIfAvailable();
            return g == null ? null : new GatewayAsks(g, workers.getIfAvailable()).answer(worker, ask);
        };
    }

    private volatile WorkerLink.EgressReports egressReports; // null in tests: refusals aren't recorded

    /**
     * Egress refusals a Worker reports become agent actions: the company is the run's (or an employee's own computer's),
     * and when the run is a task turn its user, agent, task and session are filled in. Runs with no identifiable company
     * are skipped (never recorded under the wrong tenant).
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEgressReports(org.springframework.beans.factory.ObjectProvider<com.superagent.core.security.AgentActionRecorder> recorder,
                           org.springframework.beans.factory.ObjectProvider<com.superagent.core.worker.WorkerStore> workers,
                           org.springframework.beans.factory.ObjectProvider<com.superagent.core.task.TaskTurnRunStore> taskRuns,
                           org.springframework.beans.factory.ObjectProvider<com.superagent.core.task.TaskStore> tasks,
                           org.springframework.beans.factory.ObjectProvider<com.superagent.core.task.TaskAgentStore> taskAgents) {
        this.egressReports = (worker, company, report) -> {
            com.superagent.core.security.AgentActionRecorder r = recorder.getIfAvailable();
            if (r == null) {
                return;
            }
            String c = company;
            com.superagent.core.worker.WorkerStore ws = workers.getIfAvailable();
            if ((c == null || c.isBlank()) && ws != null) {
                c = ws.find(worker).map(com.superagent.core.worker.Worker::companyId).orElse(null);
            }
            if (c == null || c.isBlank()) {
                log.debug("egress refusal from Worker {} not recorded: company unknown (host {})", worker, report.host());
                return;
            }
            String companyId = c;
            com.superagent.core.tenant.TenantContext.run(companyId, () -> {
                String userId = null, agentId = null, sessionId = null, taskId = null, runKind = null;
                com.superagent.core.task.TaskTurnRunStore runs = taskRuns.getIfAvailable();
                com.superagent.core.task.TaskTurnRun turn = runs == null || report.run() == null ? null
                        : runs.findByKey(report.run()).orElse(null);
                if (turn != null) {
                    runKind = "task";
                    taskId = turn.taskId();
                    sessionId = turn.sessionId();
                    com.superagent.core.task.TaskStore ts = tasks.getIfAvailable();
                    if (ts != null) {
                        userId = ts.findTask(taskId).map(com.superagent.core.task.Task::createdBy).orElse(null);
                    }
                    com.superagent.core.task.TaskAgentStore ta = taskAgents.getIfAvailable();
                    if (ta != null) {
                        agentId = ta.agentOf(taskId).orElse(null);
                    }
                }
                String host = report.host() == null ? null
                        : report.host().length() > 255 ? report.host().substring(0, 255) : report.host();
                r.record(new com.superagent.core.security.AgentAction(java.util.UUID.randomUUID().toString(),
                        Instant.now(), userId, agentId, runKind, sessionId, taskId, report.run(), "egress", "connect",
                        com.superagent.core.security.AgentAction.WRITE, host,
                        com.superagent.core.security.AgentAction.BLOCKED, "不在 Worker 的出网白名单内", null));
            });
        };
    }

    private volatile com.superagent.core.process.RunAdoption adoption = key -> false; // tests: none wanted back

    /** Who says which runs of an earlier control plane are wanted back; looked up when a Worker says what it still has. */
    @org.springframework.beans.factory.annotation.Autowired
    void setAdoption(org.springframework.beans.factory.ObjectProvider<com.superagent.core.process.RunAdoption> adoption) {
        this.adoption = key -> {
            com.superagent.core.process.RunAdoption a = adoption.getIfAvailable();
            return a != null && a.wanted(key);
        };
    }

    /** The Worker's link: the one its runs wait on across a drop, else a new one. */
    WorkerLink linkFor(String worker) {
        return links.computeIfAbsent(worker, k -> {
            WorkerLink link = new WorkerLink(worker);
            link.asks(asks);
            link.adoption(adoption);
            link.egressReports(egressReports);
            return link;
        });
    }

    /** Its connection ended: what runs on it waits for it to come back within the grace, else ends as lost. */
    void detach(WorkerConnection c) {
        workerSpan(c.worker(), "worker.offline");
        String key = c.workerId();
        if (!online.remove(key, c)) {
            return; // replaced by a newer connection, which has the link
        }
        WorkerLink link = links.get(key);
        if (link == null) {
            return;
        }
        link.detached();
        if (!link.busy()) {
            links.remove(key, link);
            return;
        }
        sweeper.schedule(() -> {
            if (!online.containsKey(key) && links.remove(key, link)) {
                log.warn("Worker {} not back within {}s: its runs ended unseen", c.workerId(), grace.toSeconds());
                link.closed();
            }
        }, grace.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** The link to a Worker, if it's connected. */
    public Optional<WorkerLink> link(String worker) {
        return Optional.ofNullable(online.get(worker)).map(WorkerConnection::link);
    }

    /** The Workers connected now. */
    public List<String> online() {
        return List.copyOf(online.keySet());
    }

    /** Its processes as of its last heartbeat; 0 when it isn't connected. */
    public int running(String worker) {
        WorkerConnection c = online.get(worker);
        return c == null ? 0 : c.running();
    }

    /**
     * The runs it has now: those this side holds (started ones, and ones waiting for it to come back), or those it
     * said it was running in its last heartbeat.
     */
    public int runs(String worker) {
        WorkerLink link = links.get(worker);
        return Math.max(link == null ? 0 : link.running(), running(worker));
    }

    /** Its last heartbeat while connected (with its machine's load, since 1.10); empty when it isn't connected. */
    public Optional<com.superagent.worker.protocol.Message.Heartbeat> lastBeat(String worker) {
        return Optional.ofNullable(online.get(worker)).map(WorkerConnection::lastBeat);
    }

    /** Revoked: told so and disconnected now, and what ran on it ends as lost (no grace). */
    public void disconnect(String worker) {
        String key = worker;
        WorkerLink link = links.remove(key);
        if (link != null) {
            link.closed();
        }
        WorkerConnection c = online.remove(key);
        if (c != null) {
            c.revoked();
        }
    }

    /**
     * A personal Worker files under its company; a shared platform Worker has none, so it files under the built-in
     * platform company — the operator's own view, not any customer's.
     */
    private void workerSpan(com.superagent.core.worker.Worker worker, String name) {
        if (observability == null || worker == null) {
            return;
        }
        String company = worker.companyId() == null ? com.superagent.core.tenant.Company.DEFAULT_ID
                : worker.companyId();
        com.superagent.core.tenant.TenantContext.run(company, () -> {
            java.util.Map<String, Object> attrs = new java.util.LinkedHashMap<>();
            attrs.put("worker.id", worker.id());
            attrs.put("worker.kind", worker.kind().name());
            if (worker.name() != null) {
                attrs.put("worker.name", worker.name());
            }
            attrs.put("worker.company", company);
            var span = observability.startSpan(new com.superagent.core.observability.ObsSpan(
                    java.util.UUID.randomUUID().toString(), "worker:" + worker.id(), null,
                    com.superagent.core.observability.ObsKind.WORKER, name, null, 1, Instant.now(), null,
                    com.superagent.core.observability.ObsStatus.RUNNING, null, null, null, null, null, null, null,
                    null, attrs, 1));
            span.end(com.superagent.core.observability.ObsStatus.OK);
        });
    }

    private void sweep() {
        Instant before = Instant.now().minus(silence);
        online.values().stream().filter(c -> c.lastHeard().isBefore(before)).forEach(c -> {
            log.warn("Worker {} silent since {}: counted as dropped", c.workerId(), c.lastHeard());
            detach(c);
            c.close();
        });
    }

    @Override
    public void close() {
        sweeper.shutdownNow();
        online.values().forEach(WorkerConnection::close);
        online.clear();
        links.values().forEach(WorkerLink::closed);
        links.clear();
    }
}
