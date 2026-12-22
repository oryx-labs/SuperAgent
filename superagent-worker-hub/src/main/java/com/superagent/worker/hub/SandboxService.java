package com.superagent.worker.hub;

import com.superagent.core.error.BusyException;
import com.superagent.core.error.ConflictException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.sandbox.Sandbox;
import com.superagent.core.sandbox.SandboxDriver;
import com.superagent.core.sandbox.SandboxOwners;
import com.superagent.core.sandbox.SandboxStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.UserStore;
import com.superagent.core.workspace.WorkspaceRef;
import com.superagent.worker.remote.RemoteSandboxDriver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The control plane's persistent sandboxes (docs/superagent-runtime-isolation.html §16): one per employee, one per
 * project, assigned when they are created, pinned to the first Worker that runs them, started on first use and kept
 * (stopped while idle) between uses. Handing one to another owner changes only its record: the volumes stay on the
 * Worker. Used only when the deployment runs strong isolation; weaker levels keep per-run workspaces.
 */
@Service
public class SandboxService implements SandboxOwners {

    private static final Logger log = LoggerFactory.getLogger(SandboxService.class);

    private final SandboxStore store;
    private final WorkerRegistry registry;
    private final WorkspacePlacement placement;
    private final SandboxSettings settings;
    private UserStore users; // null in tests: keys come from the owner id
    private com.superagent.core.sandbox.SandboxUsageStore usage; // null in tests: nothing recorded
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public SandboxService(SandboxStore store, WorkerRegistry registry, WorkspacePlacement placement,
                          SandboxSettings settings) {
        this.store = store;
        this.registry = registry;
        this.placement = placement;
        this.settings = settings;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setUsers(UserStore users) {
        this.users = users;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setUsage(com.superagent.core.sandbox.SandboxUsageStore usage) {
        this.usage = usage;
    }

    /** How many runs may execute in one sandbox at once (the company's setting). */
    public int maxRuns() {
        return settings.maxRuns();
    }

    /** Whether persistent sandboxes are in use now: strong isolation is expected and a Worker can run it. */
    public boolean available() {
        return placement.strongIsolation() && placement.sandboxMachine().isPresent();
    }

    // --- assignment ---

    @Override
    public void assignPersonal(String userId) {
        assign(Sandbox.KIND_PERSONAL, userId);
    }

    @Override
    public void assignProject(String projectId) {
        assign(Sandbox.KIND_PROJECT, projectId);
    }

    /** The current company's sandbox for {@code kind} and {@code ownerId}, made (a record only) when missing. */
    public Sandbox assign(String kind, String ownerId) {
        return store.findFor(kind, ownerId).orElseGet(() -> {
            Instant now = Instant.now();
            Sandbox s = new Sandbox(UUID.randomUUID().toString(), kind, ownerId, key(kind, ownerId), null, null,
                    Sandbox.STATUS_PROVISIONING, null, null, null, null, null, now, now);
            store.save(s);
            return s;
        });
    }

    public Optional<Sandbox> find(String kind, String ownerId) {
        return store.findFor(kind, ownerId);
    }

    public Optional<Sandbox> findById(String id) {
        return store.find(id);
    }

    public List<Sandbox> list() {
        return store.list();
    }

    /**
     * The sandbox's workspace, ready to run: assigned, started on its Worker (the container made on first use), and
     * its work volume root returned with the Worker it is on.
     */
    public WorkspaceRef workspace(String kind, String ownerId) throws IOException {
        Sandbox s = acquire(kind, ownerId);
        return new WorkspaceRef(s.workerId(), s.volumeRef());
    }

    /** The sandbox ensured and running, on its pinned Worker or a newly picked one. */
    public Sandbox acquire(String kind, String ownerId) throws IOException {
        return acquireById(assign(kind, ownerId).id());
    }

    /** The sandbox with {@code id} ensured and running, on its pinned Worker or a newly picked one. */
    public Sandbox acquireById(String id) throws IOException {
        Sandbox s = require(id);
        synchronized (lock(s.id())) {
            Sandbox cur = require(s.id());
            if (cur.workerId() == null) {
                var machine = placement.sandboxMachine().orElseThrow(() -> new BusyException(
                        "没有可以运行常驻沙箱的执行机器：需要在线、支持沙箱能力且满足强隔离级别的 Worker"));
                SandboxDriver driver = driver(machine.worker());
                SandboxDriver.Info info = driver.start(spec(cur, machine.isolation()));
                return save(updated(cur, machine.worker(), machine.isolation(), info, Instant.now()));
            }
            if (registry.link(cur.workerId()).isEmpty()) {
                throw new BusyException("沙箱所在的执行机器（" + cur.workerId() + "）当前离线：等它恢复连接后再继续");
            }
            SandboxDriver driver = driver(cur.workerId());
            SandboxDriver.Info info = driver.start(spec(cur, isolationOf(cur)));
            return save(updated(cur, cur.workerId(), isolationOf(cur), info, Instant.now()));
        }
    }

    /** Notes that the sandbox was used now (the idle stop counts from the last use). */
    public void touch(String id) {
        store.find(id).ifPresent(s -> {
            Instant now = Instant.now();
            if (s.lastUsedAt() == null || now.isAfter(s.lastUsedAt())) {
                store.save(s.used(now));
            }
        });
    }

    /** The personal sandbox of employee {@code user} (a username, or a user id), ready to run: its workspace root. */
    public WorkspaceRef personalWorkspace(String user) throws IOException {
        return workspace(Sandbox.KIND_PERSONAL, userId(user));
    }

    /** The project's sandbox, ready to run: its workspace root. */
    public WorkspaceRef projectWorkspace(String projectId) throws IOException {
        return workspace(Sandbox.KIND_PROJECT, projectId);
    }

    /** Resolves a username to the user id the sandbox records keep; a value that isn't a username is taken as an id. */
    private String userId(String userOrId) {
        if (users != null) {
            try {
                Optional<com.superagent.core.user.User> byName = users.findByUsername(userOrId);
                if (byName.isPresent()) {
                    return byName.get().id();
                }
            } catch (RuntimeException e) {
                // not a username (or no directory): taken as an id
            }
        }
        return userOrId;
    }

    /** The sandbox on {@code workerId} whose work volume holds {@code workdir}, if any. */
    public Optional<Sandbox> forWorkspace(String workerId, java.nio.file.Path workdir) {
        if (workerId == null || workdir == null) {
            return Optional.empty();
        }
        String path = workdir.toAbsolutePath().normalize().toString().replace('\\', '/');
        return store.listByWorker(workerId).stream()
                .filter(s -> s.volumeRef() != null && (path.equals(s.volumeRef())
                        || path.startsWith(s.volumeRef().endsWith("/") ? s.volumeRef() : s.volumeRef() + "/")))
                .findFirst();
    }

    /** Where HOME is inside {@code sandbox}: its home volume, beside its work volume. */
    public String homeOf(Sandbox sandbox) {
        String volume = sandbox.volumeRef();
        if (volume == null) {
            return null;
        }
        return volume.endsWith("/work") ? volume.substring(0, volume.length() - "/work".length()) + "/home" : null;
    }

    /** Ensures the container is made without starting it (used when assigning). */
    public Sandbox ensure(String id) throws IOException {
        Sandbox cur = require(id);
        synchronized (lock(id)) {
            if (cur.workerId() == null) {
                var machine = placement.sandboxMachine().orElseThrow(() -> new BusyException(
                        "没有可以运行常驻沙箱的执行机器"));
                SandboxDriver.Info info = driver(machine.worker()).ensure(spec(cur, machine.isolation()));
                return save(updated(cur, machine.worker(), machine.isolation(), info, Instant.now()));
            }
            if (registry.link(cur.workerId()).isEmpty()) {
                throw new BusyException("沙箱所在的执行机器（" + cur.workerId() + "）当前离线");
            }
            SandboxDriver.Info info = driver(cur.workerId()).ensure(spec(cur, isolationOf(cur)));
            return save(updated(cur, cur.workerId(), isolationOf(cur), info, Instant.now()));
        }
    }

    /** Stops the container; its volumes stay. */
    public Sandbox stop(String id) throws IOException {
        Sandbox cur = require(id);
        synchronized (lock(id)) {
            if (cur.workerId() == null) {
                return cur;
            }
            if (registry.link(cur.workerId()).isEmpty()) {
                throw new BusyException("沙箱所在的执行机器（" + cur.workerId() + "）当前离线");
            }
            SandboxDriver driver = driver(cur.workerId());
            SandboxDriver.Spec spec = spec(cur, isolationOf(cur));
            long diskMb = 0;
            try {
                Long disk = driver.stats(spec).diskUsedMb();
                diskMb = disk == null ? 0 : disk;
            } catch (IOException ignored) {
                // the load couldn't be read: the running time is still recorded
            }
            SandboxDriver.Info info = driver.stop(spec);
            Instant now = Instant.now();
            recordRunning(cur, now, diskMb);
            return save(updated(cur, cur.workerId(), isolationOf(cur), info, now));
        }
    }

    /** Throws away the container and its volumes, then makes a fresh one on the same Worker, running. */
    public Sandbox reset(String id) throws IOException {
        Sandbox cur = require(id);
        synchronized (lock(id)) {
            String worker = cur.workerId();
            String isolation = isolationOf(cur);
            if (worker == null) {
                return acquire(cur.kind(), cur.ownerId());
            }
            if (registry.link(worker).isEmpty()) {
                throw new BusyException("沙箱所在的执行机器（" + worker + "）当前离线");
            }
            SandboxDriver driver = driver(worker);
            recordRunning(cur, Instant.now(), 0);
            driver.remove(spec(cur, isolation));
            Sandbox cleared = new Sandbox(cur.id(), cur.kind(), cur.ownerId(), cur.key(), worker, isolation,
                    Sandbox.STATUS_PROVISIONING, null, null, cur.lastUsedAt(), cur.lastStartedAt(), cur.stoppedAt(),
                    cur.createdAt(), Instant.now());
            save(cleared);
            SandboxDriver.Info info = driver.start(spec(cleared, isolation));
            return save(updated(cleared, worker, isolation, info, Instant.now()));
        }
    }

    /** Removes the container and its volumes, and the record. */
    public void remove(String id) throws IOException {
        Sandbox cur = require(id);
        synchronized (lock(id)) {
            if (cur.workerId() != null) {
                if (registry.link(cur.workerId()).isEmpty()) {
                    throw new BusyException("沙箱所在的执行机器（" + cur.workerId() + "）当前离线");
                }
                driver(cur.workerId()).remove(spec(cur, isolationOf(cur)));
            }
            store.delete(id);
        }
    }

    /** What a running (or stopped) sandbox uses now: its status, CPU, memory and disk. */
    public SandboxDriver.Info stats(String id) throws IOException {
        Sandbox cur = require(id);
        if (cur.workerId() == null || registry.link(cur.workerId()).isEmpty()) {
            throw new BusyException("沙箱所在的执行机器（" + cur.workerId() + "）当前离线");
        }
        return driver(cur.workerId()).stats(spec(cur, isolationOf(cur)));
    }

    /** Reconciles the records pinned to {@code workerId} with the persistent containers the Worker still has. */
    public List<Sandbox> reconcile(String workerId) throws IOException {
        if (registry.link(workerId).isEmpty()) {
            return List.of();
        }
        Instant now = Instant.now();
        List<Sandbox> out = new java.util.ArrayList<>();
        for (SandboxDriver.Info info : driver(workerId).adopt()) {
            Sandbox cur = store.find(info.sandbox()).orElse(null);
            if (cur == null || (cur.workerId() != null && !cur.workerId().equals(workerId))) {
                continue;
            }
            Sandbox next = updated(cur, workerId, isolationOf(cur), info, now);
            out.add(save(next));
        }
        return out;
    }

    // --- handover ---

    @Override
    public void handoverPersonal(String fromUserId, String toUserId) {
        handover(Sandbox.KIND_PERSONAL, fromUserId, Sandbox.KIND_PERSONAL, toUserId);
    }

    /** Hands the sandbox with {@code id} to another owner: an employee ({@code personal}) or a project. */
    public Sandbox handoverById(String id, String toKind, String toOwnerId) {
        Sandbox s = require(id);
        String kind = toKind == null ? null : toKind.strip().toLowerCase(java.util.Locale.ROOT);
        if (!Sandbox.KIND_PERSONAL.equals(kind) && !Sandbox.KIND_PROJECT.equals(kind)) {
            throw new IllegalArgumentException("target kind must be personal or project");
        }
        if (toOwnerId == null || toOwnerId.isBlank()) {
            throw new IllegalArgumentException("target owner is required");
        }
        return handover(s.kind(), s.ownerId(), kind, toOwnerId.strip());
    }

    /**
     * Hands the sandbox of {@code fromOwner} to {@code toOwner}: only the record's owner changes; its key, Worker,
     * container and volumes stay, so the data stays where it is. The new owner's own sandbox, if it has no container
     * or volumes yet, is replaced; one with data is a conflict.
     */
    public Sandbox handover(String fromKind, String fromOwner, String toKind, String toOwner) {
        Sandbox from = store.findFor(fromKind, fromOwner)
                .orElseThrow(() -> new NotFoundException("没有这位员工的沙箱"));
        Optional<Sandbox> target = store.findFor(toKind, toOwner);
        if (target.isPresent()) {
            Sandbox t = target.get();
            if (t.id().equals(from.id())) {
                return from;
            }
            if (t.workerId() != null || t.containerRef() != null || t.volumeRef() != null) {
                throw new ConflictException("目标已有带数据的沙箱，不能交接");
            }
            store.delete(t.id());
        }
        Sandbox moved = from.withOwner(toKind, toOwner, Instant.now());
        store.save(moved);
        log.info("sandbox {} handed from {} {} to {} {}", moved.id(), fromKind, fromOwner, toKind, toOwner);
        return moved;
    }

    @Override
    public void removePersonal(String userId) {
        store.findFor(Sandbox.KIND_PERSONAL, userId).ifPresent(s -> removeQuietly(s));
    }

    @Override
    public void removeProject(String projectId) {
        store.findFor(Sandbox.KIND_PROJECT, projectId).ifPresent(s -> removeQuietly(s));
    }

    /**
     * Removes it now when its Worker can; when the Worker is offline, marks it {@code removing} so the cleanup job
     * removes it once the Worker is back.
     */
    private void removeQuietly(Sandbox s) {
        try {
            remove(s.id());
        } catch (BusyException offline) {
            save(s.removing(Instant.now()));
            log.info("sandbox {} marked for removal: its Worker is offline now", s.id());
        } catch (IOException | RuntimeException e) {
            save(s.removing(Instant.now()));
            log.warn("sandbox {} not removed now ({}): marked for cleanup", s.id(), e.toString());
        }
    }

    /**
     * Removes the sandboxes marked {@code removing} whose Worker is connected now; how many went. Called by the
     * cleanup job on every sweep.
     */
    public int sweepRemoving() {
        int removed = 0;
        for (Sandbox s : store.list()) {
            if (!s.removing()) {
                continue;
            }
            if (s.workerId() != null && registry.link(s.workerId()).isEmpty()) {
                continue; // its Worker is still away: try next time
            }
            try {
                remove(s.id());
                removed++;
            } catch (IOException | RuntimeException e) {
                log.warn("sandbox {} still not removed ({}): will retry", s.id(), e.toString());
            }
        }
        return removed;
    }

    /** Running seconds are recorded to the day the sandbox stopped on; the price is the company's per-hour rate. */
    private void recordRunning(Sandbox s, Instant at, long diskMb) {
        if (usage != null && (s.lastStartedAt() != null || diskMb > 0)) {
            long seconds = s.lastStartedAt() == null ? 0
                    : Math.max(0, java.time.Duration.between(s.lastStartedAt(), at).getSeconds());
            if (seconds > 0 || diskMb > 0) {
                usage.add(s.id(), java.time.LocalDate.ofInstant(at, java.time.ZoneOffset.UTC), seconds, diskMb, at);
            }
        }
    }

    /** The sandbox's daily usage, oldest first. */
    public List<com.superagent.core.sandbox.SandboxUsage> usage(String id) {
        return usage == null ? List.of() : usage.list(id);
    }

    /** What the sandbox's running time has cost so far, at the company's per-hour rate. */
    public double costUsd(String id) {
        long seconds = usage(id).stream().mapToLong(com.superagent.core.sandbox.SandboxUsage::runningSeconds).sum();
        return seconds / 3600.0 * settings.costPerHour();
    }

    // --- internals ---

    private Sandbox require(String id) {
        return store.find(id).orElseThrow(() -> new NotFoundException("没有这个沙箱：" + id));
    }

    private Sandbox save(Sandbox s) {
        store.save(s);
        return s;
    }

    private Object lock(String id) {
        return locks.computeIfAbsent(id, k -> new Object());
    }

    private SandboxDriver driver(String workerId) throws IOException {
        return registry.link(workerId).map(RemoteSandboxDriver::new)
                .orElseThrow(() -> new IOException("Worker " + workerId + " isn't connected now"));
    }

    private SandboxDriver.Spec spec(Sandbox s, String isolation) {
        return new SandboxDriver.Spec(s.id(), s.key(), isolation, settings.cpus(), settings.memoryMb(),
                settings.diskGb());
    }

    private static String isolationOf(Sandbox s) {
        return s.isolation() == null ? com.superagent.core.worker.IsolationLevel.DOCKER : s.isolation();
    }

    private Sandbox updated(Sandbox s, String workerId, String isolation, SandboxDriver.Info info, Instant now) {
        String status = info.status() == null ? s.status() : info.status();
        return new Sandbox(s.id(), s.kind(), s.ownerId(), s.key(), workerId, isolation, status,
                info.container() == null ? s.containerRef() : info.container(),
                info.volume() == null ? s.volumeRef() : info.volume(), now,
                Sandbox.STATUS_RUNNING.equals(status) ? now : s.lastStartedAt(),
                Sandbox.STATUS_STOPPED.equals(status) ? now : s.stoppedAt(), s.createdAt(), now);
    }

    /**
     * The directory key for a new sandbox: {@code <company>/<employee>} for a personal one (the employee's username,
     * made safe like their workspace directory) and {@code <company>/projects/<project>} for a project's.
     */
    String key(String kind, String ownerId) {
        String company = TenantContext.require();
        if (Sandbox.KIND_PERSONAL.equals(kind)) {
            String name = username(ownerId);
            return company + "/" + WorkspacePlacement.person(name == null ? ownerId : name);
        }
        return company + "/projects/" + WorkspacePlacement.person(ownerId);
    }

    private String username(String userId) {
        if (users == null) {
            return null;
        }
        try {
            return users.findById(userId).map(u -> u.username()).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
