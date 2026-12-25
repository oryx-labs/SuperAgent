package com.superagent.worker.hub;

import com.superagent.core.error.BusyException;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.runtime.process.LocalProcessLauncher;
import com.superagent.runtime.workspace.LocalWorkspaceFiles;
import com.superagent.worker.WorkerSession;
import com.superagent.worker.protocol.Loopback;
import com.superagent.worker.protocol.Message;
import com.superagent.worker.protocol.Wire;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * This machine's own Worker: on by default, it runs local repositories and is the only machine a single install needs;
 * turned off, only Workers registered from other machines take work.
 */
class LocalWorkerTest {

    private final InMemoryWorkerStore store = new InMemoryWorkerStore();
    private final Map<String, String> values = new ConcurrentHashMap<>();
    private final PersonalWorkerSettings personal = new PersonalWorkerSettings(new SystemSettingStore() {
        @Override public Map<String, String> all() { return Map.copyOf(values); }
        @Override public void put(String key, String value) { if (value == null) values.remove(key); else values.put(key, value); }
    });

    /** The embedded Worker connected and reporting a place for workspaces and the CLIs. */
    private void embeddedOnline(WorkerRegistry registry, Path base) throws Exception {
        WorkerService service = new WorkerService(store, registry);
        String credential = service.embeddedCredential().orElseThrow();
        WorkerConnection conn = new WorkerConnection(service.authenticate(credential).orElseThrow(), service, registry);
        WorkerSession machine = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
        Loopback.Pair pair = Loopback.join(conn, machine);
        conn.attach(pair.a());
        machine.attach(pair.b());
        pair.b().send(new Message.Register("embedded", Wire.MAJOR, Wire.MINOR, List.of(), Map.of(
                "clis", List.of("claude", "git"), "workspaces", base.toString())));
        for (int i = 0; i < 100 && !registry.online().contains(WorkerService.EMBEDDED); i++) {
            Thread.sleep(20);
        }
    }

    @Test
    void byDefaultLocalRepositoriesRunOnThisMachinesWorker(@TempDir Path tmp) throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            embeddedOnline(registry, tmp.resolve("ws"));
            WorkspacePlacement placement = new WorkspacePlacement(store, registry);
            placement.setPersonal(personal);

            TenantContext.call("acme", () -> {
                WorkspacePlacement.CodeMachine code = placement.forCode("/Users/ada/repo", "claude", "ada",
                        com.superagent.core.worker.WorkerPreferenceStore.MY_COMPUTER);
                assertThat(code.worker()).isEqualTo(WorkerService.EMBEDDED);
                assertThat(code.codeRoots()).isEmpty(); // this machine's disk: nothing to allow
                return null;
            });
        }
    }

    /** A cloud conversation on a single-machine install keeps its workspace on this machine's Worker, turn after turn. */
    @Test
    void aCloudConversationFitsThisMachinesWorker(@TempDir Path tmp) throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            embeddedOnline(registry, tmp.resolve("ws"));
            WorkspacePlacement placement = new WorkspacePlacement(store, registry);
            placement.setPersonal(personal);

            TenantContext.call("acme", () -> {
                String ws = placement.place("chats", "c1", "claude", "ada");
                assertThat(com.superagent.core.workspace.WorkspaceRef.of(ws).worker()).isEqualTo(WorkerService.EMBEDDED);
                assertThat(placement.fits(ws, "cloud", "ada")).isTrue();
                assertThat(placement.usable(ws)).isTrue();
                return null;
            });

            personal.setLocalAllowed(false);
            TenantContext.run("acme", () -> {
                String ws = new com.superagent.core.workspace.WorkspaceRef(WorkerService.EMBEDDED, tmp.resolve("ws").toString()).text();
                assertThat(placement.fits(ws, "cloud", "ada")).as("this machine no longer takes work").isFalse();
            });
        }
    }

    @Test
    void turnedOffOnlyOtherMachinesTakeWork(@TempDir Path tmp) throws Exception {
        personal.setLocalAllowed(false);
        try (WorkerRegistry registry = new WorkerRegistry()) {
            embeddedOnline(registry, tmp.resolve("ws"));
            WorkspacePlacement placement = new WorkspacePlacement(store, registry);
            placement.setPersonal(personal);

            TenantContext.call("acme", () -> {
                assertThatThrownBy(() -> placement.place("tasks", "t1", "claude", "ada"))
                        .as("the cloud has no Worker but this machine's").isInstanceOf(BusyException.class);
                return null;
            });
        }
    }
}
