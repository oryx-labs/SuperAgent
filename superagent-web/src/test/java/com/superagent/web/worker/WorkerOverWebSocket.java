package com.superagent.web.worker;

import com.superagent.api.ApiPaths;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.Worker;
import com.superagent.core.worker.WorkerStore;
import com.superagent.runtime.process.LocalProcessLauncher;
import com.superagent.runtime.workspace.LocalWorkspaceFiles;
import com.superagent.worker.WorkerClient;
import com.superagent.worker.WorkerCredential;
import com.superagent.worker.WorkerSession;
import com.superagent.worker.hub.WorkerRegistry;
import com.superagent.worker.hub.WorkerService;
import com.superagent.worker.remote.WorkerLink;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.websocket.servlet.WebSocketServletAutoConfiguration;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The control plane's Worker endpoint on a real port, and a Java Worker connected to it with a token: one for all the
 * tests that need it (started on first use, stopped with the JVM).
 */
final class WorkerOverWebSocket {

    static final String COMPANY = "acme";

    private static WorkerOverWebSocket shared;

    final ConfigurableApplicationContext app;
    final WorkerClient client;
    final WorkerLink link;
    /** The Worker's id, and the credential it was given. */
    final String workerId;
    final WorkerCredential credential;

    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebSocketServletAutoConfiguration.class, org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration.class,
            org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration.class})
    @Import({WorkerSocketConfiguration.class, WorkerTransferController.class, WorkerResourceRoutes.class})
    static class Endpoint {
        @Bean WorkerStore workerStore() { return new MemoryStore(); }
        @Bean WorkerRegistry workerRegistry() { return new WorkerRegistry(); }
        @Bean WorkerService workerService(WorkerStore s, WorkerRegistry r) { return new WorkerService(s, r); }
        @Bean com.superagent.worker.hub.HttpTransfers transfers() { return new com.superagent.worker.hub.HttpTransfers(); }
    }

    /** Mirrors the management route that used to shadow the WebSocket endpoint. */
    @RestController
    static class WorkerResourceRoutes {
        @DeleteMapping(ApiPaths.WORKERS + "/{id}")
        void delete(@PathVariable String id) {
        }
    }

    static synchronized WorkerOverWebSocket shared() throws Exception {
        if (shared == null) {
            shared = new WorkerOverWebSocket();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                shared.client.close();
                shared.app.close();
            }));
        }
        return shared;
    }

    private WorkerOverWebSocket() throws Exception {
        app = new SpringApplication(Endpoint.class).run("--server.port=0", "--spring.main.banner-mode=off");
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        WorkerService service = app.getBean(WorkerService.class);
        String token = TenantContext.call(com.superagent.core.tenant.Company.DEFAULT_ID, () -> service.newToken("Default", "root").secret());
        credential = WorkerCredential.of(token);
        URI server = URI.create("ws://127.0.0.1:" + port + ApiPaths.WORKER_CONNECT);
        client = new WorkerClient(server, credential, "tck", List.of(), Map.of(), () -> {
            WorkerSession session = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
            session.http(new com.superagent.worker.WorkerHttp(server, credential));
            return session;
        });
        client.start();
        if (!client.awaitRegistered(Duration.ofSeconds(20))) {
            throw new IllegalStateException("the Worker didn't register");
        }
        WorkerRegistry registry = app.getBean(WorkerRegistry.class);
        workerId = registry.online().get(0);
        link = registry.link(workerId).orElseThrow();
    }

    /** The store, in memory: what registering and connecting need. */
    static final class MemoryStore implements WorkerStore {
        private final java.util.Map<String, String> options = new java.util.concurrent.ConcurrentHashMap<>();
        @Override public java.util.Optional<String> options(String id) { return java.util.Optional.ofNullable(options.get(id)); }
        @Override public void setOptions(String id, String o) { options.put(id, o); }

        private final Map<String, Worker> workers = new ConcurrentHashMap<>();
        private final Map<String, String> credentials = new ConcurrentHashMap<>();

        @Override public void create(Worker w, String hash) { workers.put(w.id(), w); credentials.put(hash, w.id()); }
        @Override public Optional<Worker> find(String id) { return Optional.ofNullable(workers.get(id)); }
        @Override public List<Worker> list() { return List.copyOf(workers.values()); }
        @Override public void setCredential(String id, String hash) {
            credentials.values().removeIf(id::equals);
            credentials.put(hash, id);
        }
        @Override public Optional<Worker> byCredentialHash(String hash) {
            return Optional.ofNullable(credentials.get(hash)).map(workers::get);
        }
        @Override public void setState(String id, Worker.State state) { workers.computeIfPresent(id, (k, w) -> w.withState(state)); }
        @Override public void registered(String id, String name, String isolation, int capacity, String version, String info,
                                         Instant at) {
            workers.computeIfPresent(id, (k, w) -> new Worker(id, w.kind(), name, isolation, capacity, w.state(), version, info,
                    at, w.createdAt()));
        }
        @Override public void seen(String id, Instant at) { }
        @Override public void delete(String id) { workers.remove(id); credentials.values().removeIf(id::equals); }
        private final java.util.Map<String, com.superagent.core.worker.RegistrationToken> tokens =
                new java.util.concurrent.ConcurrentHashMap<>();
        @Override public java.util.List<com.superagent.core.worker.RegistrationToken> registrationTokens() {
            return java.util.List.copyOf(tokens.values());
        }
        @Override public Optional<com.superagent.core.worker.RegistrationToken> registrationToken(String id) {
            return Optional.ofNullable(tokens.get(id));
        }
        @Override public Optional<com.superagent.core.worker.RegistrationToken> enabledRegistrationTokenByHash(String hash) {
            return tokens.values().stream().filter(t -> !t.disabled() && t.tokenHash().equals(hash)).findFirst();
        }
        @Override public void createRegistrationToken(com.superagent.core.worker.RegistrationToken t) { tokens.put(t.id(), t); }
        @Override public void updateRegistrationToken(String id, String name, boolean disabled) {
            tokens.computeIfPresent(id, (k, t) -> new com.superagent.core.worker.RegistrationToken(t.id(), name,
                    t.tokenHash(), disabled, t.createdBy(), t.createdAt(), t.lastUsedAt(), t.companyId()));
        }
        @Override public void deleteRegistrationToken(String id) { tokens.remove(id); }
        @Override public void registrationTokenUsed(String id, Instant at) {
            tokens.computeIfPresent(id, (k, t) -> t.usedAt(at));
        }
    }
}
