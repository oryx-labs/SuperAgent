package com.superagent.worker.hub;

import com.superagent.core.error.ForbiddenException;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.Worker;
import com.superagent.worker.protocol.Channel;
import com.superagent.worker.protocol.Loopback;
import com.superagent.worker.protocol.Message;
import com.superagent.worker.protocol.Wire;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Registration, credentials, heartbeats and revocation, over a channel in memory (the carrier is the web module's). */
class WorkerHubTest {

    private final InMemoryWorkerStore store = new InMemoryWorkerStore();

    /** A Worker's end: what it's told, and whether its connection was closed. */
    private static final class Machine implements Channel.Receiver {
        final BlockingQueue<Message> in = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);
        Channel out;

        @Override public void receive(Message m) { in.add(m); }
        @Override public void closed() { closed.countDown(); }

        Message next() throws InterruptedException {
            Message m = in.poll(5, TimeUnit.SECONDS);
            assertThat(m).isNotNull();
            return m;
        }
    }

    private static Machine connect(String secret, WorkerRegistry registry, WorkerService service) {
        WorkerConnection c = new WorkerConnection(service.authenticate(secret).orElseThrow(), service, registry);
        Machine m = new Machine();
        Loopback.Pair pair = Loopback.join(c, m);
        c.attach(pair.a());
        m.out = pair.b();
        return m;
    }

    @Test
    void anyEnabledTokenRegistersAWorkerWhichThenConnectsWithItsOwnCredential() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerService service = new WorkerService(store, registry);
            assertThatThrownBy(() -> TenantContext.call("acme", () -> service.newToken("Default", "u1")))
                    .as("the platform's machines: not a company's to manage").isInstanceOf(ForbiddenException.class);
            assertThat(TenantContext.call(Company.DEFAULT_ID, service::tokens)).isEmpty();
            WorkerService.NewToken made = TenantContext.call(Company.DEFAULT_ID, () -> service.newToken("Default", "root"));
            String token = made.secret();
            assertThat(token).startsWith("lwr_");
            assertThat(TenantContext.call(Company.DEFAULT_ID, service::tokens)).as("never the token, only its name and when")
                    .extracting(WorkerService.TokenView::name).containsExactly("Default");
            assertThatThrownBy(() -> TenantContext.call("acme", service::tokens)).isInstanceOf(ForbiddenException.class);
            assertThat(service.authenticate(token).orElseThrow().registering()).isTrue();
            assertThat(service.authenticate("lwr_wrong")).isEmpty();

            var connected = new java.util.concurrent.atomic.AtomicInteger();
            registry.onOnline(connected::incrementAndGet);
            Machine first = connect(token, registry, service);
            first.out.send(new Message.Register("build-01", Wire.MAJOR, Wire.MINOR, List.of(), Map.of("os", "linux", "sandbox", true)));
            Message.Registered given = (Message.Registered) first.next();
            String id = given.workerId();
            assertThat(given.credential()).startsWith("lwk_");
            assertThat(store.rows.values()).noneMatch(r -> r.toString().contains(given.credential()));
            waitUntil(() -> registry.online().contains(id));
            waitUntil(() -> connected.get() == 1);
            Worker w = store.find(id).orElseThrow();
            assertThat(w.kind()).isEqualTo(Worker.Kind.SHARED);
            assertThat(w.isolation()).isEqualTo("bwrap");
            assertThat(w.info()).contains("linux");
            assertThat(store.tokens.get(made.token().id()).lastUsedAt()).as("when it last registered a Worker").isNotNull();

            first.out.close();
            waitUntil(() -> store.find(id).orElseThrow().state() == Worker.State.LOST);

            Machine again = connect(given.credential(), registry, service);
            again.out.send(new Message.Register("build-01", Wire.MAJOR, Wire.MINOR, List.of(), Map.of()));
            Message.Registered back = (Message.Registered) again.next();
            assertThat(back.workerId()).isEqualTo(id);
            assertThat(back.credential()).as("it has one").isNull();
            assertThat(store.list()).hasSize(1);
            assertThat(store.find(id).orElseThrow().state()).isEqualTo(Worker.State.ONLINE);

            TenantContext.run(Company.DEFAULT_ID, () -> service.disable(id));
            assertThat(store.find(id).orElseThrow().state()).isEqualTo(Worker.State.DRAINING);
            TenantContext.run(Company.DEFAULT_ID, () -> service.enable(id));
            assertThat(store.find(id).orElseThrow().state()).as("connected: takes work again").isEqualTo(Worker.State.ONLINE);

            TenantContext.run(Company.DEFAULT_ID, () -> service.delete(id));
            assertThat(again.closed.await(5, TimeUnit.SECONDS)).as("disconnected at once").isTrue();
            assertThat(registry.online()).isEmpty();
            assertThat(service.authenticate(given.credential())).isEmpty();
            assertThat(store.find(id)).as("off the list").isEmpty();
        }
    }

    /** Several tokens at once: only the enabled ones register; disabling one leaves the others working. */
    @Test
    void onlyEnabledTokensRegisterWorkersAndDeletingOneLeavesRegisteredWorkersAlone() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerService service = new WorkerService(store, registry);
            WorkerService.NewToken a = TenantContext.call(Company.DEFAULT_ID, () -> service.newToken("build", "root"));
            WorkerService.NewToken b = TenantContext.call(Company.DEFAULT_ID, () -> service.newToken("laptops", "root"));

            TenantContext.run(Company.DEFAULT_ID, () -> service.updateToken(a.token().id(), "renamed", true));
            assertThat(store.tokens.get(a.token().id()).name()).isEqualTo("renamed");
            assertThat(service.authenticate(a.secret())).as("disabled: can't register").isEmpty();
            assertThat(service.authenticate(b.secret())).as("the other one still can").isPresent();

            Machine worker = connect(b.secret(), registry, service);
            worker.out.send(new Message.Register("w", Wire.MAJOR, Wire.MINOR, List.of(), Map.of()));
            String id = ((Message.Registered) worker.next()).workerId();

            TenantContext.run(Company.DEFAULT_ID, () -> service.deleteToken(b.token().id()));
            assertThat(service.authenticate(b.secret())).as("gone: can't register").isEmpty();
            assertThat(store.find(id)).as("a Worker registered with it keeps its record and credential").isPresent();
        }
    }

    /** Disabling keeps the connection and its runs: it only stops taking new work. */
    @Test
    void disablingAWorkerStopsNewWorkWithoutBreakingWhatRunsOnIt() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerService service = new WorkerService(store, registry);
            WorkerService.Registered created = service.register("w", Map.of(), "1.6");
            Machine worker = connect(created.credential(), registry, service);
            worker.out.send(new Message.Register("w", Wire.MAJOR, Wire.MINOR, List.of(), Map.of()));
            worker.next();
            worker.out.send(new Message.Heartbeat(2));
            waitUntil(() -> registry.running(created.worker().id()) == 2);

            TenantContext.run(Company.DEFAULT_ID, () -> service.disable(created.worker().id()));
            assertThat(store.find(created.worker().id()).orElseThrow().state()).isEqualTo(Worker.State.DRAINING);
            assertThat(registry.online()).as("still connected: its runs go on").contains(created.worker().id());
            assertThat(registry.runs(created.worker().id())).isEqualTo(2);
            assertThat(worker.closed.await(1, TimeUnit.SECONDS)).as("not disconnected").isFalse();

            TenantContext.run(Company.DEFAULT_ID, () -> service.enable(created.worker().id()));
            assertThat(store.find(created.worker().id()).orElseThrow().state()).isEqualTo(Worker.State.ONLINE);
        }
    }

    /** A Worker with runs on it is refused: its runs would be left without a machine to report to. */
    @Test
    void aWorkerStillRunningSomethingIsNotDeleted() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerService service = new WorkerService(store, registry);
            WorkerService.Registered created = service.register("w", Map.of(), "1.6");
            Machine worker = connect(created.credential(), registry, service);
            worker.out.send(new Message.Register("w", Wire.MAJOR, Wire.MINOR, List.of(), Map.of()));
            worker.next();
            worker.out.send(new Message.Heartbeat(1));
            waitUntil(() -> registry.runs(created.worker().id()) == 1);

            assertThatThrownBy(() -> TenantContext.run(Company.DEFAULT_ID, () -> service.delete(created.worker().id())))
                    .isInstanceOf(com.superagent.core.error.ConflictException.class)
                    .hasMessageContaining("先禁用它");
            assertThat(store.find(created.worker().id())).isPresent();

            worker.out.send(new Message.Heartbeat(0));
            waitUntil(() -> registry.runs(created.worker().id()) == 0);
            TenantContext.run(Company.DEFAULT_ID, () -> service.delete(created.worker().id()));
            assertThat(store.find(created.worker().id())).as("its tasks are done: deleted").isEmpty();
        }
    }

    /** v0.4 §4: below the minimum version it's refused, new or known; a known one's page says why. */
    @Test
    void aWorkerBelowTheMinimumVersionIsRefusedAndItsPageSaysToUpgrade() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerService service = new WorkerService(store, registry, "0.2.0");
            String token = TenantContext.call(Company.DEFAULT_ID, () -> service.newToken("Default", "root").secret());

            Machine old = connect(token, registry, service);
            old.out.send(new Message.Register("old", Wire.MAJOR, Wire.MINOR, List.of(), Map.of("version", "0.1.9-RELEASE")));
            Message.Refused refused = (Message.Refused) old.next();
            assertThat(refused.error().code()).isEqualTo(Message.ErrorCode.unsupported_version);
            assertThat(refused.error().message()).contains("0.1.9-RELEASE", "0.2.0", "升级");
            assertThat(store.list()).as("nothing registered").isEmpty();

            WorkerService.Registered known = service.register("known", Map.of(), "0.2.0");
            Machine unversioned = connect(known.credential(), registry, service);
            unversioned.out.send(new Message.Register("known", Wire.MAJOR, Wire.MINOR, List.of(), Map.of("os", "linux")));
            assertThat(((Message.Refused) unversioned.next()).error().message()).contains("未知");
            Worker noted = store.find(known.worker().id()).orElseThrow();
            assertThat(noted.info()).contains("refused", "最低版本 0.2.0");
            assertThat(registry.online()).isEmpty();

            Machine upgraded = connect(known.credential(), registry, service);
            upgraded.out.send(new Message.Register("known", Wire.MAJOR, Wire.MINOR, List.of(), Map.of("version", "0.10.0")));
            assertThat(upgraded.next()).isInstanceOf(Message.Registered.class);
            Worker now = store.find(known.worker().id()).orElseThrow();
            assertThat(now.version()).isEqualTo("0.10.0");
            assertThat(now.info()).doesNotContain("refused");
        }
    }

    @Test
    void itMustRegisterFirstInAVersionWeSpeakAndStaysOnlyWhileItBeats() throws Exception {
        try (WorkerRegistry registry = new WorkerRegistry(Duration.ofSeconds(2))) {
            WorkerService service = new WorkerService(store, registry);
            WorkerService.Registered created = service.register("w", Map.of(), "1.6");

            Machine first = connect(created.credential(), registry, service);
            first.out.send(new Message.Heartbeat(0));
            assertThat(((Message.Refused) first.next()).error().code()).isEqualTo(Message.ErrorCode.invalid);
            assertThat(first.closed.await(5, TimeUnit.SECONDS)).isTrue();

            Machine newer = connect(created.credential(), registry, service);
            newer.out.send(new Message.Register("w", Wire.MAJOR + 1, 0, List.of(), null));
            assertThat(((Message.Refused) newer.next()).error().code()).isEqualTo(Message.ErrorCode.unsupported_version);

            Machine ok = connect(created.credential(), registry, service);
            ok.out.send(new Message.Register("w", Wire.MAJOR, Wire.MINOR, List.of(), null));
            ok.next();
            for (int i = 0; i < 8; i++) { // beating, well inside the silence allowed: stays
                ok.out.send(new Message.Heartbeat(0));
                Thread.sleep(200);
            }
            assertThat(registry.online()).containsExactly(created.worker().id());
            assertThat(ok.closed.await(10, TimeUnit.SECONDS)).as("silent: counted as gone").isTrue();
            assertThat(registry.online()).isEmpty();
        }
    }

    private static void waitUntil(java.util.function.BooleanSupplier ok) throws InterruptedException {
        for (int i = 0; i < 100 && !ok.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(ok.getAsBoolean()).isTrue();
    }
}
