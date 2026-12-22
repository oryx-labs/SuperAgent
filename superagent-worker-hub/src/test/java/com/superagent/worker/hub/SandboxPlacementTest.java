package com.superagent.worker.hub;

import com.superagent.core.process.LaunchSpec;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/** Strong isolation: new workspaces go in the employee's or project's sandbox, and runs execute inside its container. */
class SandboxPlacementTest {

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

    private static final class FakeDriver implements SandboxDriver {
        final Map<String, String> status = new ConcurrentHashMap<>();

        @Override public String isolation() { return "docker"; }
        @Override public Info ensure(Spec spec) { status.putIfAbsent(spec.sandbox(), "stopped"); return info(spec, status.get(spec.sandbox())); }
        @Override public Info start(Spec spec) { status.put(spec.sandbox(), "running"); return info(spec, "running"); }
        @Override public Info stop(Spec spec) { status.put(spec.sandbox(), "stopped"); return info(spec, "stopped"); }
        @Override public void remove(Spec spec) { status.remove(spec.sandbox()); }
        @Override public Exec exec(Spec spec, List<String> argv, String workdir, Map<String, String> env, Long timeoutMillis) { return new Exec(0, "", ""); }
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

    @Test
    void strongIsolationPlacesWorkspacesInSandboxesAndRoutesRunsIntoTheirContainer() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerSession machine = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
            machine.sandboxes(() -> List.of(driver));
            WorkerService service = new WorkerService(workers, registry);
            WorkerService.Registered c = service.register("build-01", INFO, "1.21");
            WorkerService.Caller owner = service.authenticate(c.credential()).orElseThrow();
            WorkerConnection conn = new WorkerConnection(owner, service, registry);
            Channel.Receiver remote = machine;
            Loopback.Pair pair = Loopback.join(conn, remote);
            conn.attach(pair.a());
            machine.attach(pair.b());
            pair.b().send(new Message.Register("build-01", Wire.MAJOR, Wire.MINOR, List.of(), INFO));
            for (int i = 0; i < 1000 && registry.link(c.worker().id()).isEmpty(); i++) {
                Thread.sleep(10);
            }
            machine.resume();

            IsolationSettings isolation = new IsolationSettings(systemSettings);
            TenantContext.run(Company.DEFAULT_ID, () -> isolation.setPlatformDefault("docker"));
            SandboxService sandboxes = new SandboxService(store, registry,
                    placement(workers, registry, isolation, null), new SandboxSettings(systemSettings));
            WorkspacePlacement placement = placement(workers, registry, isolation, sandboxes);
            Routing routing = new Routing(registry);
            routing.setWorkers(workers);
            routing.setIsolation(isolation);
            routing.setSandboxes(sandboxes);

            TenantContext.run("acme", () -> {
                try {
                    String personal = placement.place("chats", "c1", null, "u1", "cloud");
                    WorkspaceRef ref = WorkspaceRef.of(personal);
                    assertThat(ref.root()).isEqualTo("/data/sandboxes/acme/u1/work/chats/c1");
                    assertThat(ref.worker()).isEqualTo(c.worker().id());
                    Sandbox box = sandboxes.find(Sandbox.KIND_PERSONAL, "u1").orElseThrow();
                    assertThat(box.status()).isEqualTo(Sandbox.STATUS_RUNNING);

                    String project = placement.placeInProject("p1", "tasks", "t1", null, "u1", "cloud");
                    assertThat(WorkspaceRef.of(project).root())
                            .isEqualTo("/data/sandboxes/acme/projects/p1/work/tasks/t1");

                    LaunchSpec spec = LaunchSpec.in(ref, List.of("/bin/echo", "hi")).confined(List.of())
                            .isolation("docker");
                    LaunchSpec out = routing.outbound(spec);
                    assertThat(out.sandbox()).isEqualTo(box.containerRef());
                    assertThat(out.sandboxHome()).isEqualTo("/data/sandboxes/acme/u1/home");

                    // A workspace outside any sandbox keeps the per-run container.
                    LaunchSpec elsewhere = LaunchSpec.of(List.of("/bin/echo"), java.nio.file.Path.of("/data/workspaces/acme/u1/chats/x"))
                            .on(c.worker().id()).confined(List.of()).isolation("docker");
                    assertThat(routing.outbound(elsewhere).sandbox()).isNull();
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }

    private static WorkspacePlacement placement(InMemoryWorkerStore workers, WorkerRegistry registry,
                                                IsolationSettings isolation, SandboxService sandboxes) {
        WorkspacePlacement p = new WorkspacePlacement(workers, registry);
        p.setIsolation(isolation);
        p.setSandboxes(new org.springframework.beans.factory.support.StaticListableBeanFactory(
                sandboxes == null ? java.util.Map.of() : java.util.Map.of("sandboxService", sandboxes))
                .getBeanProvider(SandboxService.class));
        return p;
    }
}
