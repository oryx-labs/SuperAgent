package com.superagent.runtime.cli;

import com.superagent.core.chat.AgentEvent;
import com.superagent.core.chat.AgentEventSink;
import com.superagent.core.chat.AgentEventType;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.AgentRunner;
import com.superagent.core.chat.Cancellation;
import com.superagent.core.process.Placeholders;
import com.superagent.core.process.StagedFile;
import com.superagent.core.workspace.WorkspaceRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;


import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs a CLI that prints newline-delimited JSON: start it in the workspace, feed it the prompt, turn each line into
 * events. Subclasses say how to invoke the CLI and read its lines. The CLI's own session id (which it mints itself)
 * is kept in the workspace, keyed by SuperAgent's session id, so the next turn can resume it. The key travels in the
 * environment, never argv.
 */
abstract class JsonLineCliRunner implements AgentRunner, com.superagent.core.process.IdleProcesses {

    private static final Logger log = LoggerFactory.getLogger(JsonLineCliRunner.class);

    protected record Line(AgentEventType type, String payload) {
    }

    /** Reads one run's output. A SYSTEM line carries the CLI's session id. */
    protected interface LineParser {
        List<Line> parse(String line);

        /** What the end of the output adds, e.g. the final result. */
        default List<Line> finish() {
            return List.of();
        }

        /** The tokens the output reported, for a run on {@code model}; empty when the CLI prints none. */
        default List<com.superagent.core.usage.TokenUsage> tokens(String model) {
            return List.of();
        }
    }

    private final String command;
    private final long timeoutSeconds;
    private final Object[] sessionLocks = java.util.stream.IntStream.range(0, 256).mapToObj(i -> new Object()).toArray();
    private CliPaths cliPaths; // null in tests: the command runs from the process PATH as given

    protected JsonLineCliRunner(String command, long timeoutSeconds) {
        this.command = command;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Autowired(required = false)
    void setCliPaths(CliPaths cliPaths) {
        this.cliPaths = cliPaths;
    }

    protected final String command() {
        return command;
    }

    protected final long timeoutSeconds() {
        return timeoutSeconds;
    }

    /** Conversations' CLIs kept running between turns over ACP; null = every turn starts its own. */
    private AcpKeptSessions kept;

    /**
     * Keeps each conversation's CLI running between turns, spoken to over ACP, when {@code on}: {@code idleMinutes}
     * without a turn closes one, and at most {@code max} are kept.
     */
    protected final void keepOverAcp(boolean on, CliAcpProfile profile, com.superagent.runtime.mcp.McpGrants grants,
                                     long idleMinutes, int max) {
        kept = on ? new AcpKeptSessions(profile, grants, java.time.Duration.ofMinutes(idleMinutes), max) : null;
    }

    /** Conversations' CLIs kept running between turns, each turn's message on stdin as stream-json; null = none. */
    private StreamJsonKeptSessions streamKept;

    /**
     * Keeps each conversation's CLI running between turns, reading every turn's message as stream-json on stdin, when
     * {@code on}: for a Claude Code clone whose one-shot command ({@link #buildCommand}) takes the prompt on stdin.
     */
    protected final void keepOverStreamJson(boolean on, com.superagent.runtime.mcp.McpGrants grants, long idleMinutes, int max) {
        streamKept = on ? new StreamJsonKeptSessions(this, grants, java.time.Duration.ofMinutes(idleMinutes), max,
                StreamJsonKeptSessions.FIRST_LINE) : null;
    }

    /** Tests: keep the CLI running between turns, taking it as not reading messages after {@code firstLine} of silence. */
    final StreamJsonKeptSessions keepOverStreamJson(com.superagent.runtime.mcp.McpGrants grants, java.time.Duration firstLine) {
        streamKept = new StreamJsonKeptSessions(this, grants, java.time.Duration.ofMinutes(10), 20, firstLine);
        return streamKept;
    }

    @Override
    public void runChat(AgentRunRequest request, AgentEventSink sink, Cancellation cancellation) {
        StreamJsonKeptSessions k = streamKept;
        if (k != null && precondition(request) == null && k.run(request, sink, cancellation)) {
            return;
        }
        run(request, sink, cancellation);
    }

    @Override
    public boolean prewarmChat(AgentRunRequest request, Runnable release) {
        StreamJsonKeptSessions k = streamKept;
        if (k != null && precondition(request) == null && k.prewarm(request, release)) {
            return true;
        }
        release.run();
        return false;
    }

    @Override
    public int closeIdle(String worker) {
        AcpKeptSessions k = kept;
        StreamJsonKeptSessions s = streamKept;
        return (k == null ? 0 : k.closeIdleOn(worker)) + (s == null ? 0 : s.closeIdleOn(worker));
    }

    @jakarta.annotation.PreDestroy
    void closeKept() {
        if (kept != null) {
            kept.closeAll();
        }
        if (streamKept != null) {
            streamKept.closeAll();
        }
    }

    /**
     * Starts {@code cmd} the way this CLI's turns start: where the conversation's workspace is, sandboxed, with this
     * runner's environment plus {@code moreEnv}, and {@code staged} written first (removed when it ends).
     */
    final com.superagent.core.process.LaunchedProcess launch(AgentRunRequest request, List<String> cmd,
                                                           List<StagedFile> staged, Map<String, String> moreEnv)
            throws IOException {
        Map<String, String> env = new java.util.LinkedHashMap<>(environment(request));
        env.putAll(moreEnv);
        com.superagent.core.process.LaunchSpec spec = com.superagent.core.process.LaunchSpec
                .in(com.superagent.core.workspace.WorkspaceRef.of(request.workspaceDir()), cmd).findCli(cliPaths != null)
                .env(env).confined(request.addDirs()).key(request.runKey())
                .companyKey(request.credential() != null).egressDomain(request.egressDomain());
        for (StagedFile f : staged) {
            spec = spec.stage(f);
        }
        return com.superagent.runtime.process.Processes.launcher().launch(spec);
    }

    /** The CLI's own config a process kept running needs besides its command line (a home holding its key); none here. */
    protected void stageHome(AgentRunRequest request, List<StagedFile> staged) throws IOException {
    }

    /** Records the CLI's own session id, for a runner that speaks a protocol instead of printing it (ACP). */
    protected final void rememberSession(AgentRunRequest request, String id) {
        recordSession(request, id == null ? "" : id);
    }

    /** Serializes runs that share a CLI home while allowing unrelated sessions to run concurrently. */
    protected final Object sessionLock(AgentRunRequest request) {
        return sessionLocks[Math.floorMod(java.util.Objects.hash(request.workspaceDir(), request.sessionId()), sessionLocks.length)];
    }

    /**
     * The argv. Files the CLI needs for this run only (its MCP config, its settings) go in {@code staged}: the machine
     * that runs it writes them there and removes them when it ends; the argv and env name them by placeholder.
     */
    protected abstract List<String> buildCommand(AgentRunRequest request, String resumeId, List<StagedFile> staged) throws IOException;

    /** Variables for this run: the key and endpoint. */
    protected abstract Map<String, String> environment(AgentRunRequest request) throws IOException;

    protected abstract LineParser newParser();

    /**
     * For a CLI that doesn't print its token usage but logs it: a note of where its logs stand before the run, so
     * {@link #loggedTokens} reads only what the run added. Null when there's nothing to note.
     */
    protected Object beforeRun(AgentRunRequest request) {
        return null;
    }

    /** The tokens the run logged since {@code before}; empty by default (the output carries them). */
    protected List<com.superagent.core.usage.TokenUsage> loggedTokens(AgentRunRequest request, Object before) {
        return List.of();
    }

    /** Why the run can't start (e.g. no key configured), or null. On an employee's own account their login is the key. */
    protected String precondition(AgentRunRequest request) {
        return request.credential() == null && !request.localAccount() ? "还没有配置 " + type().cliName() + " 的 API Key：请到 Models 页的 API Key 里添加" : null;
    }

    /** What goes on stdin; null when the prompt is in argv. */
    protected String stdin(AgentRunRequest request, String resumeId) {
        return prompt(request, resumeId);
    }

    /** These CLIs take no separate system prompt in print mode: a new conversation carries it in the first message. */
    protected static String prompt(AgentRunRequest request, String resumeId) {
        String system = resumeId == null ? request.systemPromptWithMemory() : null;
        return system == null || system.isBlank() ? request.prompt() : system + "\n\n---\n\n" + request.prompt();
    }

    /** Whether the run may change things (Claude-style allowlist): chooses the CLI's permission mode. */
    protected static boolean canWrite(AgentRunRequest request) {
        return request.skipPermissions() || (request.allowedTools() != null
                && request.allowedTools().stream().anyMatch(List.of("Edit", "Write", "Bash")::contains));
    }

    @Override
    public void run(AgentRunRequest request, AgentEventSink sink, Cancellation cancellation) {
        long seq = 0;
        String problem = precondition(request);
        if (problem != null) {
            emit(sink, request, seq, AgentEventType.ERROR, problem);
            return;
        }
        if (kept != null && kept.run(request, sink, cancellation)) {
            return; // answered on the CLI kept from earlier turns; nothing was started for this one
        }
        String resumeId = request.isFirstTurn() ? null : readSession(request);
        Object logsBefore = beforeRun(request);
        List<StagedFile> staged = new ArrayList<>();
        com.superagent.core.process.LaunchedProcess process = null;
        var timedOut = new java.util.concurrent.atomic.AtomicBoolean();
        var finished = new java.util.concurrent.atomic.AtomicBoolean();
        Thread deadline = null;
        try {
            List<String> cmd = buildCommand(request, resumeId, staged);
            log.info("session {} starting {} (cwd={}, model={}, images={})", request.sessionId(), command,
                    request.workspaceDir(), request.model(), request.images().size());
            process = launch(request, cmd, staged, Map.of());
            var launched = process;
            cancellation.onCancel(launched::kill);
            deadline = Thread.ofVirtual().name(command + "-deadline").start(() -> {
                try {
                    Thread.sleep(java.time.Duration.ofSeconds(timeoutSeconds));
                    if (!finished.get() && !cancellation.isCancelled()) {
                        timedOut.set(true);
                        launched.kill();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            try (OutputStream in = process.stdin()) {
                String stdin = stdin(request, resumeId);
                if (stdin != null) {
                    in.write(stdin.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            finished.set(true);
            cancellation.onCancel(null);
            if (deadline != null) deadline.interrupt();
            if (process != null) process.kill();
            if (!cancellation.isCancelled()) {
                emit(sink, request, seq, AgentEventType.ERROR, timedOut.get()
                        ? command + " timed out after " + timeoutSeconds + "s"
                        : "Failed to start " + command + ": " + e.getMessage());
            }
            return;
        }
        StringBuilder stderr = new StringBuilder();
        var runningProcess = process;
        Thread drain = new Thread(() -> drain(runningProcess.stderr(), stderr), command + "-stderr-" + request.sessionId());
        drain.setDaemon(true);
        drain.start();

        // The deadline also covers a blocking stdout read; waitFor alone cannot do that.
        LineParser parser = newParser();
        boolean concluded = false;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.stdout(), StandardCharsets.UTF_8))) {
            String line;
            List<Line> parsed = new ArrayList<>();
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    parsed.addAll(parser.parse(line));
                }
                for (Line l : parsed) {
                    if (l.type() == AgentEventType.SYSTEM) {
                        recordSession(request, l.payload());
                    }
                    concluded |= l.type() == AgentEventType.RESULT || l.type() == AgentEventType.ERROR;
                    emit(sink, request, seq++, l.type(), l.payload());
                }
                parsed.clear();
            }
            if (timedOut.get()) return;
            for (Line l : parser.finish()) {
                concluded |= l.type() == AgentEventType.RESULT || l.type() == AgentEventType.ERROR;
                emit(sink, request, seq++, l.type(), l.payload());
            }
            if (!process.waitFor(java.time.Duration.ofSeconds(timeoutSeconds))) {
                timedOut.set(true);
                process.kill();
                return;
            }
            drain.join(2000);
            int code = process.exitCode();
            if (code != 0 && !concluded && !cancellation.isCancelled()) {
                String why;
                synchronized (stderr) {
                    why = stderr.toString().strip();
                }
                emit(sink, request, seq, AgentEventType.ERROR, command + " exited with code " + code + (why.isEmpty() ? "" : ": " + why));
            }
        } catch (IOException e) {
            process.kill();
            if (!timedOut.get() && !cancellation.isCancelled()) {
                emit(sink, request, seq, AgentEventType.ERROR, command + " run failed: " + e.getMessage());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.kill();
            emit(sink, request, seq, AgentEventType.ERROR, command + " run interrupted");
        } finally {
            finished.set(true);
            cancellation.onCancel(null);
            deadline.interrupt();
            if (timedOut.get() && !cancellation.isCancelled()) {
                emit(sink, request, seq++, AgentEventType.ERROR, command + " timed out after " + timeoutSeconds + "s");
            }
            List<com.superagent.core.usage.TokenUsage> used = new ArrayList<>(parser.tokens(modelOf(request)));
            used.addAll(loggedTokens(request, logsBefore));
            Tokens.emit(sink, request.sessionId(), seq + 1, used);
        }
    }

    /** The model a run is billed under: the one requested, or the CLI's own default. */
    protected static String modelOf(AgentRunRequest request) {
        return request.model() == null || request.model().isBlank() ? "default" : request.model();
    }

    /** The CLI's own session id for this conversation, once it has said it; null before. */
    protected String sessionOf(AgentRunRequest request) {
        return readSession(request);
    }

    private String readSession(AgentRunRequest request) {
        return CliSessions.find(request.sessionId(), type().cliName()).orElse(null);
    }

    private void recordSession(AgentRunRequest request, String id) {
        CliSessions.save(request.sessionId(), type().cliName(), id);
    }

    /** This conversation's state directory for a CLI, on the machine that runs it: for the argv, env and staged files. */
    protected static String sessionState(AgentRunRequest request, String name) {
        return Placeholders.cliSession(name, request.sessionId());
    }

    /** The same directory, to read what the CLI left there (its logs); null outside a company (a unit test). */
    protected static WorkspaceRef sessionStateRef(AgentRunRequest request, String name) {
        return com.superagent.core.tenant.TenantContext.current().map(c -> {
            WorkspaceRef ws = WorkspaceRef.of(request.workspaceDir());
            String employee = CliHomes.employeeOf(java.nio.file.Path.of(ws.root()), c);
            return WorkspaceRef.cliSession(ws.worker(), c, employee, name, request.sessionId());
        }).orElse(null);
    }

    /** Filters Node's own warnings, which every CLI prints here and aren't an explanation of anything. */
    static void drain(InputStream stream, StringBuilder out) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("NODE_TLS_REJECT_UNAUTHORIZED") || line.contains("--trace-warnings")) {
                    continue;
                }
                synchronized (out) {
                    out.append(line).append('\n');
                    if (out.length() > 2048) {
                        out.delete(0, out.length() - 2048);
                    }
                }
            }
        } catch (IOException e) {
            // the process went away; whatever was read stands
        }
    }

    private static void emit(AgentEventSink sink, AgentRunRequest request, long seq, AgentEventType type, String payload) {
        sink.emit(new AgentEvent(request.sessionId(), null, seq, type, payload, Instant.now()));
    }
}
