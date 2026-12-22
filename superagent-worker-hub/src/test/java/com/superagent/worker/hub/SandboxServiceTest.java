package com.superagent.worker.hub;

import com.superagent.core.error.ConflictException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.sandbox.Sandbox;
import com.superagent.core.sandbox.SandboxDriver;
import com.superagent.core.sandbox.SandboxStore;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.workspace.WorkspaceRef;
import com.superagent.runtime.process.LocalProcessLauncher;
import com.superagent.runtime.workspace.LocalWorkspaceFiles;
import com.superagent.worker.WorkerSession;
import com.superagent.worker.protocol.Channel;
import com.superagent.worker.protocol.Loopback;
import com.superagent.worker.protocol.Message;
import com.superagent.worker.protocol.Wire;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Control-plane persistent sandboxes: assigned on creation, started on first use on a strong Worker, handed over. */
class SandboxServiceTest {

    private static final class MemorySandboxStore implements SandboxStore {
        final Map<String, Sandbox> rows = new ConcurrentHashMap<>();

        @Override public List<Sandbox> list() { return new ArrayList<>(rows.values()); }
        @Override public List<Sandbox> listByWorker(String workerId) {
            return rows.values().stream().filter(s -> workerId.equals(s.workerId())).toList();
        }
        @Override public Optional<Sandbox> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<Sandbox> findFor(String kind, String ownerId) {
            return rows.values().stream().filter(s -> s.kind().equals(kind) && s.ownerId().equals(ownerId)).findFirst();
        }
        @Override public void save(Sandbox s) { rows.put(s.id(), s); }
        @Override public void delete(String id) { rows.remove(id); }
    }

    /** A fake Worker-side driver: containers as statuses in memory. */
    private static final class FakeDriver implements SandboxDriver {
        final Map<String, String> status = new ConcurrentHashMap<>();

        @Override public String isolation() { return "docker"; }

        @Override public Info ensure(Spec spec) {
            status.putIfAbsent(spec.sandbox(), "stopped");
            return info(spec, status.get(spec.sandbox()));
        }

        @Override public Info start(Spec spec) {
            status.put(spec.sandbox(), "running");
            return info(spec, "running");
        }

        @Override public Info stop(Spec spec) {
            status.put(spec.sandbox(), "stopped");
            return info(spec, "stopped");
        }

        @Override public void remove(Spec spec) { status.remove(spec.sandbox()); }

        @Override public Exec exec(Spec spec, List<String> argv, String workdir, Map<String, String> env,
                                   Long timeoutMillis) {
            return new Exec(0, "", "");
        }

        @Override public List<Info> adopt() { return List.of(); }

        @Override public Info stats(Spec spec) { return info(spec, status.getOrDefault(spec.sandbox(), "stopped")); }

        @Override public Runnable confine(ProcessBuilder pb, String container, Integer maxRuns) { return () -> { }; }

        private static Info info(Spec spec, String status) {
            return new Info(spec.sandbox(), "superagent-box-" + spec.sandbox(),
                    "/data/sandboxes/" + spec.key() + "/work", "/data/sandboxes/" + spec.key() + "/home", status,
                    null, null, null);
        }
    }

    private final Map<String, Map<String, String>> settingsByCompany = new ConcurrentHashMap<>();
    private final SystemSettingStore systemSettings = new SystemSettingStore() {
        @Override public Map<String, String> all() {
            return settingsByCompany.computeIfAbsent(TenantContext.require(), c -> new ConcurrentHashMap<>());
        }
        @Override public void put(String key, String value) { all().put(key, value); }
    };

    private final InMemoryWorkerStore workers = new InMemoryWorkerStore();
    private final MemorySandboxStore store = new MemorySandboxStore();
    private final FakeDriver driver = new FakeDriver();

    private static final Map<String, Object> INFO = Map.of(
            "workspaces", "/data/workspaces", "isolation", "docker", "supported", List.of("docker"),
            "capabilities", List.of("sandbox-persistent"), "clis", List.of("claude"), "capacity", 4);

    /** Registers a Worker reporting strong isolation and the persistent-sandbox capability, and connects it. */
    private static String connect(WorkerRegistry registry, WorkerService service, WorkerSession session) throws Exception {
        WorkerService.Registered c = service.register("build-01", INFO, "1.21");
        WorkerService.Caller owner = service.authenticate(c.credential()).orElseThrow();
        WorkerConnection conn = new WorkerConnection(owner, service, registry);
        Channel.Receiver machine = session;
        Loopback.Pair pair = Loopback.join(conn, machine);
        conn.attach(pair.a());
        session.attach(pair.b());
        pair.b().send(new Message.Register("build-01", Wire.MAJOR, Wire.MINOR, List.of(), INFO));
        for (int i = 0; i < 1000 && registry.link(c.worker().id()).isEmpty(); i++) {
            Thread.sleep(10);
        }
        session.resume();
        return c.credential();
    }

    /** The same Worker connects again with the credential it was given (its id stays the same). */
    private static void reconnect(WorkerRegistry registry, WorkerService service, WorkerSession session,
                                  String credential) throws Exception {
        WorkerService.Caller owner = service.authenticate(credential).orElseThrow();
        WorkerConnection conn = new WorkerConnection(owner, service, registry);
        Channel.Receiver machine = session;
        Loopback.Pair pair = Loopback.join(conn, machine);
        conn.attach(pair.a());
        session.attach(pair.b());
        pair.b().send(new Message.Register("build-01", Wire.MAJOR, Wire.MINOR, List.of(), INFO));
        for (int i = 0; i < 1000 && registry.link(owner.known().id()).isEmpty(); i++) {
            Thread.sleep(10);
        }
        session.resume();
    }

    private SandboxService service(WorkerRegistry registry, IsolationSettings isolation) {
        WorkspacePlacement placement = new WorkspacePlacement(workers, registry);
        placement.setIsolation(isolation);
        return new SandboxService(store, registry, placement, new SandboxSettings(systemSettings));
    }

    private IsolationSettings strongIsolation() {
        IsolationSettings isolation = new IsolationSettings(systemSettings);
        TenantContext.run(Company.DEFAULT_ID, () -> isolation.setPlatformDefault("docker"));
        return isolation;
    }

    @Test
    void aPersonalSandboxIsAssignedThenStartedOnFirstUseAndResetAndRemoved() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerSession machine = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
            machine.sandboxes(() -> List.of(driver));
            connect(registry, new WorkerService(workers, registry), machine);
            IsolationSettings isolation = strongIsolation();
            SandboxService sandboxes = service(registry, isolation);

            TenantContext.run("acme", () -> {
                try {
                assertThat(sandboxes.available()).isTrue();
                sandboxes.assignPersonal("u1");
                Sandbox assigned = sandboxes.find(Sandbox.KIND_PERSONAL, "u1").orElseThrow();
                assertThat(assigned.status()).isEqualTo(Sandbox.STATUS_PROVISIONING);
                assertThat(assigned.workerId()).isNull();
                assertThat(assigned.containerRef()).isNull();
                assertThat(assigned.key()).isEqualTo("acme/u1");

                WorkspaceRef ws = sandboxes.workspace(Sandbox.KIND_PERSONAL, "u1");
                Sandbox running = sandboxes.findById(assigned.id()).orElseThrow();
                assertThat(running.status()).isEqualTo(Sandbox.STATUS_RUNNING);
                assertThat(running.workerId()).isNotNull();
                assertThat(running.isolation()).isEqualTo("docker");
                assertThat(running.containerRef()).isEqualTo("superagent-box-" + assigned.id());
                assertThat(running.volumeRef()).isEqualTo("/data/sandboxes/acme/u1/work");
                assertThat(running.key()).as("the key stays the directory it was made under").isEqualTo("acme/u1");
                assertThat(ws.worker()).isEqualTo(running.workerId());
                assertThat(ws.root()).isEqualTo("/data/sandboxes/acme/u1/work");

                assertThat(sandboxes.stop(running.id()).status()).isEqualTo(Sandbox.STATUS_STOPPED);
                assertThat(sandboxes.reset(running.id()).status()).isEqualTo(Sandbox.STATUS_RUNNING);

                sandboxes.remove(running.id());
                assertThat(sandboxes.findById(running.id())).isEmpty();
                assertThat(driver.status).doesNotContainKey(assigned.id());
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }

    @Test
    void idleSandboxesAreStoppedAndOldOnesAreDeletedWhenAutoDestroyIsOn() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerSession machine = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
            machine.sandboxes(() -> List.of(driver));
            connect(registry, new WorkerService(workers, registry), machine);
            IsolationSettings isolation = strongIsolation();
            SandboxService sandboxes = service(registry, isolation);
            MemoryUsageStore usage = new MemoryUsageStore();
            sandboxes.setUsage(usage);
            SandboxSettings settings = new SandboxSettings(systemSettings);
            com.superagent.core.tenant.CompanyStore companies = new com.superagent.core.tenant.CompanyStore() {
                @Override public List<Company> list() {
                    Instant now = Instant.now();
                    return List.of(new Company("acme", "Acme", true, null, now, now));
                }
                @Override public Optional<Company> find(String id) { return Optional.empty(); }
                @Override public Company save(Company c) { return c; }
            };
            SandboxReaper reaper = new SandboxReaper(sandboxes, settings, companies);

            TenantContext.run("acme", () -> {
                try {
                    sandboxes.assignPersonal("u1");
                    sandboxes.workspace(Sandbox.KIND_PERSONAL, "u1");
                    Sandbox running = sandboxes.find(Sandbox.KIND_PERSONAL, "u1").orElseThrow();
                    Instant twoHoursAgo = Instant.now().minus(2, java.time.temporal.ChronoUnit.HOURS);
                    store.save(new Sandbox(running.id(), running.kind(), running.ownerId(), running.key(),
                            running.workerId(), running.isolation(), running.status(), running.containerRef(),
                            running.volumeRef(), twoHoursAgo, twoHoursAgo, running.stoppedAt(), running.createdAt(),
                            twoHoursAgo));
                    settings.setCostPerHour(0.5);

                    reaper.sweepCompany();

                    assertThat(sandboxes.findById(running.id()).orElseThrow().status()).isEqualTo(Sandbox.STATUS_STOPPED);
                    assertThat(usage.list(running.id())).singleElement().satisfies(u ->
                            assertThat(u.runningSeconds()).isBetween(7200L, 7300L));
                    assertThat(sandboxes.costUsd(running.id())).isBetween(1.0, 1.02);

                    settings.setAutoDestroy(true);
                    Sandbox stopped = sandboxes.findById(running.id()).orElseThrow();
                    Instant tenDaysAgo = Instant.now().minus(10, java.time.temporal.ChronoUnit.DAYS);
                    store.save(new Sandbox(stopped.id(), stopped.kind(), stopped.ownerId(), stopped.key(),
                            stopped.workerId(), stopped.isolation(), stopped.status(), stopped.containerRef(),
                            stopped.volumeRef(), tenDaysAgo, stopped.lastStartedAt(), stopped.stoppedAt(),
                            stopped.createdAt(), tenDaysAgo));

                    reaper.sweepCompany();

                    assertThat(sandboxes.findById(running.id())).isEmpty();
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }

    private static final class MemoryUsageStore implements com.superagent.core.sandbox.SandboxUsageStore {
        final Map<String, List<com.superagent.core.sandbox.SandboxUsage>> rows = new ConcurrentHashMap<>();

        @Override public void add(String sandboxId, java.time.LocalDate day, long runningSeconds, long diskMb,
                                  Instant at) {
            rows.computeIfAbsent(sandboxId, k -> new ArrayList<>()).add(
                    new com.superagent.core.sandbox.SandboxUsage(sandboxId, day, runningSeconds, diskMb, at));
        }
        @Override public List<com.superagent.core.sandbox.SandboxUsage> list(String sandboxId) {
            return rows.getOrDefault(sandboxId, List.of());
        }
        @Override public List<com.superagent.core.sandbox.SandboxUsage> listByDay(java.time.LocalDate day) {
            return rows.values().stream().flatMap(List::stream).filter(u -> u.day().equals(day)).toList();
        }
    }

    @Test
    void unavailableWithoutStrongIsolation() {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            SandboxService sandboxes = service(registry, new IsolationSettings(systemSettings));
            TenantContext.run("acme", () -> assertThat(sandboxes.available()).isFalse());
        }
    }

    @Test
    void assigningTwiceKeepsTheSameRecordAndProjectsGetTheirOwnKey() {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            SandboxService sandboxes = service(registry, new IsolationSettings(systemSettings));
            TenantContext.run("acme", () -> {
                Sandbox a = sandboxes.assign(Sandbox.KIND_PERSONAL, "u1");
                Sandbox b = sandboxes.assign(Sandbox.KIND_PERSONAL, "u1");
                assertThat(b.id()).isEqualTo(a.id());
                assertThat(sandboxes.assign(Sandbox.KIND_PROJECT, "p1").key()).isEqualTo("acme/projects/p1");
            });
        }
    }

    @Test
    void aSandboxWhoseWorkerIsOfflineIsMarkedAndRemovedOnceTheWorkerIsBack() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerSession machine = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
            machine.sandboxes(() -> List.of(driver));
            WorkerService workerService = new WorkerService(workers, registry);
            String credential = connect(registry, workerService, machine);
            IsolationSettings isolation = strongIsolation();
            SandboxService sandboxes = service(registry, isolation);

            String[] id = new String[1];
            TenantContext.run("acme", () -> {
                try {
                    sandboxes.assignPersonal("u1");
                    sandboxes.workspace(Sandbox.KIND_PERSONAL, "u1");
                    Sandbox running = sandboxes.find(Sandbox.KIND_PERSONAL, "u1").orElseThrow();
                    id[0] = running.id();
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
            });

            // The Worker goes away (revoked/disconnected): the employee is deleted while it is offline.
            workers.list().forEach(w -> registry.disconnect(w.id()));
            for (int i = 0; i < 500 && !registry.online().isEmpty(); i++) {
                Thread.sleep(10);
            }
            TenantContext.run("acme", () -> {
                sandboxes.removePersonal("u1");
                Sandbox left = sandboxes.findById(id[0]).orElseThrow();
                assertThat(left.status()).isEqualTo(Sandbox.STATUS_REMOVING);
                assertThat(sandboxes.sweepRemoving()).as("its Worker is still offline: nothing goes yet").isZero();
                assertThat(sandboxes.findById(id[0])).isPresent();
            });

            // The Worker is back (same Worker, its own credential): the cleanup sweep removes it.
            reconnect(registry, workerService, machine, credential);
            TenantContext.run("acme", () -> {
                assertThat(sandboxes.sweepRemoving()).isEqualTo(1);
                assertThat(sandboxes.findById(id[0])).isEmpty();
                assertThat(driver.status).doesNotContainKey(id[0]);
            });
        }
    }

    @Test
    void handoverChangesOwnerButKeepsKeyAndData() {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            SandboxService sandboxes = service(registry, new IsolationSettings(systemSettings));
            TenantContext.run("acme", () -> {
                Sandbox from = sandboxes.assign(Sandbox.KIND_PERSONAL, "u1");
                Sandbox emptyTarget = sandboxes.assign(Sandbox.KIND_PERSONAL, "u2");

                sandboxes.handoverPersonal("u1", "u2");
                Sandbox moved = sandboxes.find(Sandbox.KIND_PERSONAL, "u2").orElseThrow();
                assertThat(moved.id()).isEqualTo(from.id());
                assertThat(moved.key()).isEqualTo(from.key());
                assertThat(sandboxes.findById(emptyTarget.id())).isEmpty();
                assertThatThrownBy(() -> sandboxes.handoverPersonal("u1", "u2"))
                        .isInstanceOf(NotFoundException.class);

                Sandbox withData = sandboxes.findById(from.id()).orElseThrow().placed("w1", "docker", "ctr", "/v",
                        Instant.now());
                store.save(withData);
                sandboxes.assign(Sandbox.KIND_PERSONAL, "u3");
                assertThatThrownBy(() -> sandboxes.handoverPersonal("u3", "u2")).isInstanceOf(ConflictException.class);
            });
        }
    }
}
