package com.superagent.worker.remote;

import com.superagent.core.sandbox.SandboxDriver;
import com.superagent.worker.protocol.Message;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Persistent sandbox operations carried out on a Worker over its connection ({@code sandbox.call} /
 * {@code sandbox.result}). Each call is one request answered by the same {@code id}.
 */
public final class RemoteSandboxDriver implements SandboxDriver {

    private final WorkerLink link;

    public RemoteSandboxDriver(WorkerLink link) {
        this.link = link;
    }

    @Override
    public String isolation() {
        return null; // decided per request by the sandbox's level
    }

    @Override
    public Runnable confine(ProcessBuilder pb, String container, Integer maxRuns) {
        throw new UnsupportedOperationException("a run is confined inside the Worker, not here");
    }

    @Override
    public Info ensure(Spec spec) throws IOException {
        return info(link.sandbox(call(Message.SandboxOp.ensure, spec, null, null, null, null)));
    }

    @Override
    public Info start(Spec spec) throws IOException {
        return info(link.sandbox(call(Message.SandboxOp.start, spec, null, null, null, null)));
    }

    @Override
    public Info stop(Spec spec) throws IOException {
        return info(link.sandbox(call(Message.SandboxOp.stop, spec, null, null, null, null)));
    }

    @Override
    public void remove(Spec spec) throws IOException {
        Message.SandboxResult r = link.sandbox(call(Message.SandboxOp.remove, spec, null, null, null, null));
        if (r.error() != null) {
            fail(r);
        }
    }

    @Override
    public Exec exec(Spec spec, List<String> argv, String workdir, Map<String, String> env, Long timeoutMillis)
            throws IOException {
        Message.SandboxResult r = link.sandbox(call(Message.SandboxOp.exec, spec, argv, workdir, env, timeoutMillis));
        if (r.error() != null) {
            fail(r);
        }
        return new Exec(r.exitCode(), r.stdout(), r.stderr());
    }

    @Override
    public List<Info> adopt() throws IOException {
        Message.SandboxResult r = link.sandbox(new Message.SandboxCall(WorkerLink.newId(), Message.SandboxOp.adopt,
                null, null, null, null, null));
        if (r.error() != null) {
            fail(r);
        }
        return r.sandboxes() == null ? List.of() : r.sandboxes().stream().map(RemoteSandboxDriver::info).toList();
    }

    @Override
    public Info stats(Spec spec) throws IOException {
        return info(link.sandbox(call(Message.SandboxOp.stats, spec, null, null, null, null)));
    }

    private static Message.SandboxCall call(Message.SandboxOp op, Spec spec, List<String> argv, String workdir,
                                            Map<String, String> env, Long timeoutMillis) {
        Message.SandboxSpec s = new Message.SandboxSpec(spec.sandbox(), spec.key(), spec.isolation(), spec.cpus(),
                spec.memoryMb(), spec.diskGb());
        return new Message.SandboxCall(WorkerLink.newId(), op, s, argv, workdir, env, timeoutMillis);
    }

    private static Info info(Message.SandboxResult r) throws IOException {
        if (r.error() != null) {
            fail(r);
        }
        return info(r.info());
    }

    private static Info info(Message.SandboxInfo i) {
        return new Info(i.sandbox(), i.container(), i.volume(), i.home(), i.status(), i.cpuPercent(), i.memoryUsedMb(),
                i.diskUsedMb());
    }

    private static void fail(Message.SandboxResult r) throws IOException {
        Message.ErrorBody e = r.error();
        if (e.code() == Message.ErrorCode.invalid) {
            throw new IllegalArgumentException(e.message());
        }
        throw new IOException(e.message());
    }
}
