package com.superagent.worker;

import com.superagent.core.sandbox.SandboxDriver;
import com.superagent.runtime.process.LocalProcessLauncher;
import com.superagent.runtime.workspace.LocalWorkspaceFiles;
import com.superagent.worker.protocol.Channel;
import com.superagent.worker.protocol.Message;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** Persistent sandbox operations carried by a Worker session: answered with the same id, errors as error bodies. */
class SandboxCallTest {

    private static final class FakeDriver implements SandboxDriver {
        final List<String> calls = new CopyOnWriteArrayList<>();

        @Override public String isolation() { return "docker"; }

        @Override public Info ensure(Spec spec) { calls.add("ensure"); return info(spec, "stopped"); }

        @Override public Info start(Spec spec) { calls.add("start"); return info(spec, "running"); }

        @Override public Info stop(Spec spec) { calls.add("stop"); return info(spec, "stopped"); }

        @Override public void remove(Spec spec) { calls.add("remove"); }

        @Override public Exec exec(Spec spec, List<String> argv, String workdir, Map<String, String> env,
                                   Long timeoutMillis) throws IOException {
            calls.add("exec " + String.join(" ", argv));
            if (argv.contains("fail")) {
                throw new IOException("boom");
            }
            return new Exec(0, "ok", "");
        }

        @Override public List<Info> adopt() {
            calls.add("adopt");
            return List.of(info(new Spec("sb-1", "acme/alice", "docker", 2, 2048, 5), "stopped"));
        }

        @Override public Info stats(Spec spec) { calls.add("stats"); return info(spec, "running"); }

        @Override public Runnable confine(ProcessBuilder pb, String container, Integer maxRuns) { return () -> { }; }

        private static Info info(Spec spec, String status) {
            return new Info(spec.sandbox(), "superagent-box-" + spec.sandbox(),
                    "/data/sandboxes/" + spec.key() + "/work", "/data/sandboxes/" + spec.key() + "/home", status,
                    null, null, null);
        }
    }

    private static final Message.SandboxSpec SPEC =
            new Message.SandboxSpec("sb-1", "acme/alice", "docker", 2.0, 2048, 5);

    private static WorkerSession session(FakeDriver driver) {
        WorkerSession session = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
        session.sandboxes(() -> List.of(driver));
        return session;
    }

    private static Message answer(WorkerSession session, Message.SandboxCall call) throws Exception {
        List<Message> sent = new CopyOnWriteArrayList<>();
        session.attach(new Channel() {
            @Override public void send(Message m) { sent.add(m); }
            @Override public void close() { }
        });
        session.receive(call);
        for (int i = 0; i < 500 && sent.isEmpty(); i++) {
            Thread.sleep(10);
        }
        assertThat(sent).hasSize(1);
        return sent.get(0);
    }

    @Test
    void operationsComeBackWithTheSameId() throws Exception {
        FakeDriver driver = new FakeDriver();
        WorkerSession session = session(driver);

        Message.SandboxResult ensured = (Message.SandboxResult) answer(session,
                new Message.SandboxCall("c1", Message.SandboxOp.ensure, SPEC, null, null, null, null));
        assertThat(ensured.id()).isEqualTo("c1");
        assertThat(ensured.error()).isNull();
        assertThat(ensured.info().container()).isEqualTo("superagent-box-sb-1");
        assertThat(ensured.info().status()).isEqualTo("stopped");

        Message.SandboxResult started = (Message.SandboxResult) answer(session,
                new Message.SandboxCall("c2", Message.SandboxOp.start, SPEC, null, null, null, null));
        assertThat(started.info().status()).isEqualTo("running");

        Message.SandboxResult exec = (Message.SandboxResult) answer(session,
                new Message.SandboxCall("c3", Message.SandboxOp.exec, SPEC, List.of("echo", "hi"), "/w",
                        Map.of("HOME", "/h"), 5000L));
        assertThat(exec.exitCode()).isZero();
        assertThat(exec.stdout()).isEqualTo("ok");

        Message.SandboxResult adopted = (Message.SandboxResult) answer(session,
                new Message.SandboxCall("c4", Message.SandboxOp.adopt, null, null, null, null, null));
        assertThat(adopted.sandboxes()).hasSize(1);

        assertThat(driver.calls).containsExactly("ensure", "start", "exec echo hi", "adopt");
    }

    @Test
    void failuresAreAnErrorBodyNotAnException() throws Exception {
        FakeDriver driver = new FakeDriver();
        WorkerSession session = session(driver);

        Message.SandboxResult io = (Message.SandboxResult) answer(session,
                new Message.SandboxCall("c1", Message.SandboxOp.exec, SPEC, List.of("fail"), null, null, null));
        assertThat(io.error().code()).isEqualTo(Message.ErrorCode.io);
        assertThat(io.error().message()).contains("boom");

        Message.SandboxResult unknown = (Message.SandboxResult) answer(session,
                new Message.SandboxCall("c2", Message.SandboxOp.ensure,
                        new Message.SandboxSpec("sb-1", "acme/alice", "gvisor", 2.0, 2048, 5), null, null, null, null));
        assertThat(unknown.error().code()).isEqualTo(Message.ErrorCode.invalid);

        WorkerSession none = new WorkerSession(new LocalProcessLauncher(null), new LocalWorkspaceFiles());
        Message.SandboxResult unavailable = (Message.SandboxResult) answer(none,
                new Message.SandboxCall("c3", Message.SandboxOp.ensure, SPEC, null, null, null, null));
        assertThat(unavailable.error().code()).isEqualTo(Message.ErrorCode.invalid);
    }
}
