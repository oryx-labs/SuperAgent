package com.superagent.web.worker;

import com.superagent.api.ApiPaths;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.runtime.process.LocalProcessLauncher;
import com.superagent.runtime.workspace.LocalWorkspaceFiles;
import com.superagent.worker.WorkerClient;
import com.superagent.worker.WorkerCredential;
import com.superagent.worker.WorkerSession;
import com.superagent.worker.hub.WorkerRegistry;
import com.superagent.worker.hub.WorkerService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Only the current registration token or a Worker's own, unrevoked credential opens the endpoint: anything else is
 * turned away before the upgrade.
 */
// Starts a Spring Boot application, which sets up the JVM's one Logback context as it starts: two at once break each
// other (ConcurrentModificationException in LoggerContext). Every test that starts one takes this lock.
@org.junit.jupiter.api.parallel.ResourceLock("spring-boot-logging")
class WorkerEndpointTest {

    private static int status(String auth) throws Exception {
        return status(auth, ApiPaths.WORKER_CONNECT);
    }

    private static int status(String auth, String path) throws Exception {
        WorkerOverWebSocket w = WorkerOverWebSocket.shared();
        int port = ((ServletWebServerApplicationContext) w.app).getWebServer().getPort();
        WebSocket.Builder b = HttpClient.newHttpClient().newWebSocketBuilder();
        if (auth != null) {
            b.header("Authorization", auth);
        }
        Throwable t = catchThrowable(() -> b.buildAsync(URI.create("ws://127.0.0.1:" + port + path),
                new WebSocket.Listener() { }).join().abort());
        if (t == null) {
            return 101;
        }
        return t instanceof CompletionException c && c.getCause() instanceof WebSocketHandshakeException h
                ? h.getResponse().statusCode() : -1;
    }

    @Test
    void aWrongMissingDisabledOrDeletedSecretGetsNoSocket() throws Exception {
        assertThat(status(null)).isEqualTo(401);
        assertThat(status("Bearer lwk_not-a-credential")).isEqualTo(401);

        WorkerOverWebSocket w = WorkerOverWebSocket.shared();
        WorkerService service = w.app.getBean(WorkerService.class);
        WorkerService.NewToken token = TenantContext.call(Company.DEFAULT_ID, () -> service.newToken("Default", "root"));
        assertThat(status("Bearer " + token.secret())).as("a registration token").isEqualTo(101);
        // Workers installed before the endpoint moved: same checks, same socket.
        assertThat(status("Bearer " + token.secret(), ApiPaths.WORKER_CONNECT_LEGACY)).as("the old address").isEqualTo(101);
        assertThat(status(null, ApiPaths.WORKER_CONNECT_LEGACY)).as("the old address, no token").isEqualTo(401);
        WorkerService.NewToken second = TenantContext.call(Company.DEFAULT_ID, () -> service.newToken("Other", "root"));
        assertThat(status("Bearer " + token.secret())).as("several work at once").isEqualTo(101);
        TenantContext.run(Company.DEFAULT_ID, () -> service.updateToken(token.token().id(), null, true));
        assertThat(status("Bearer " + token.secret())).as("disabled").isEqualTo(401);
        assertThat(status("Bearer " + second.secret())).as("the other still registers").isEqualTo(101);

        // A second Worker registers, is given its credential, and is deleted.
        String fresh = second.secret();
        int port = ((ServletWebServerApplicationContext) w.app).getWebServer().getPort();
        WorkerCredential credential = WorkerCredential.of(fresh);
        URI server = URI.create("ws://127.0.0.1:" + port + ApiPaths.WORKER_CONNECT);
        try (WorkerClient other = new WorkerClient(server, credential, "other", List.of(), Map.of(),
                () -> new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles()))) {
            other.start();
            assertThat(other.awaitRegistered(Duration.ofSeconds(20))).isTrue();
            assertThat(credential.current()).startsWith("lwk_");
            assertThat(status("Bearer " + credential.current())).isEqualTo(101);
            String id = w.app.getBean(WorkerRegistry.class).online().stream().filter(i -> !i.equals(w.workerId))
                    .findFirst().orElseThrow();
            TenantContext.run(Company.DEFAULT_ID, () -> service.delete(id));
            assertThat(status("Bearer " + credential.current())).isEqualTo(401);
            long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!other.stopped() && System.nanoTime() < until) {
                Thread.sleep(50);
            }
            assertThat(other.stopped()).as("told it's revoked: its runs end now and it stops connecting").isTrue();
        }
        try (WorkerClient turnedAway = new WorkerClient(server, WorkerCredential.of("lwk_not-a-credential"), "nobody",
                List.of(), Map.of(), () -> new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles()))) {
            turnedAway.start();
            long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!turnedAway.stopped() && System.nanoTime() < until) {
                Thread.sleep(50);
            }
            assertThat(turnedAway.stopped()).as("401 at the upgrade: retrying won't change it").isTrue();
        }
    }
}
