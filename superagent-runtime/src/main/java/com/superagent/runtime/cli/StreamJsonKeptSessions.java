package com.superagent.runtime.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.chat.AgentEvent;
import com.superagent.core.chat.AgentEventSink;
import com.superagent.core.chat.AgentEventType;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.Cancellation;
import com.superagent.core.process.LaunchedProcess;
import com.superagent.core.process.StagedFile;
import com.superagent.runtime.mcp.McpGrants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Keeps a conversation's stream-json CLI (a Claude Code clone such as Qoder CN) running between its turns: started
 * with {@code --input-format stream-json}, it reads each turn's message from stdin and answers without starting Node,
 * loading its config and connecting its MCP servers again — seconds on every turn, more on an employee's computer.
 * One per session, closed after it sits idle, when the pool or its Worker is full, or as soon as anything it was
 * started with changes ({@link ClaudeWarmSessions#fingerprint}).
 *
 * <p>Nothing here changes what a turn does, only how fast it starts: whatever can't be done kept falls back to the
 * ordinary one-shot run. A CLI that says nothing at all to its first kept message (it doesn't take messages this way)
 * is not kept again on that machine until restart, so it costs that wait once.
 */
final class StreamJsonKeptSessions {

    private static final Logger log = LoggerFactory.getLogger(StreamJsonKeptSessions.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    /** How long a freshly started CLI may stay silent before it is taken not to read messages on stdin. */
    static final Duration FIRST_LINE = Duration.ofSeconds(60);

    private final JsonLineCliRunner runner;
    private final McpGrants grants; // null in tests without MCP
    private final Duration idle;
    private final int max;
    private final Duration firstLine;
    /** Machines (Worker ids; "" for this one) whose CLI didn't answer a kept message: their turns start it each time. */
    private final java.util.Set<String> unsupported = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Idle kept CLIs by session, least recently used first; one is taken out while it runs a turn. */
    private final Map<String, Kept> idleBySession = new LinkedHashMap<>(16, 0.75f, true);
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "stream-json-kept");
        t.setDaemon(true);
        return t;
    });

    StreamJsonKeptSessions(JsonLineCliRunner runner, McpGrants grants, Duration idle, int max, Duration firstLine) {
        this.runner = runner;
        this.grants = grants;
        this.idle = idle;
        this.max = Math.max(1, max);
        this.firstLine = firstLine;
        timer.scheduleWithFixedDelay(this::closeIdle, 30, 30, TimeUnit.SECONDS);
    }

    /** Runs the turn on the session's kept CLI, starting one if needed; false when nothing was done. */
    boolean run(AgentRunRequest request, AgentEventSink sink, Cancellation cancellation) {
        if (unsupported.contains(machine(request)) || !request.images().isEmpty()) {
            return false;
        }
        String fingerprint = ClaudeWarmSessions.fingerprint(request);
        Kept kept;
        synchronized (idleBySession) {
            kept = idleBySession.remove(request.sessionId());
        }
        String stale = kept == null ? null
                : ClaudeWarmSessions.stale(kept.alive(), kept.fingerprint, kept.instructions, fingerprint, request);
        if (stale != null) {
            log.info("session {}: kept {} {} can't take this turn ({}); starting another",
                    request.sessionId(), runner.command(), kept.process.pid(), stale);
            kept.close();
            kept = null;
        }
        if (kept == null) {
            try {
                kept = start(request, fingerprint);
            } catch (IOException | IllegalArgumentException e) {
                log.warn("session {}: could not keep {} running ({}); running the turn the ordinary way",
                        request.sessionId(), runner.command(), e.getMessage());
                return false;
            }
        } else {
            log.info("session {}: reusing kept {} {}", request.sessionId(), runner.command(), kept.process.pid());
        }
        Outcome outcome = kept.turn(request, sink, cancellation);
        if (outcome == Outcome.SILENT) {
            unsupported.add(machine(request));
            log.warn("{} on {} said nothing within {}s to a message on stdin: not kept running between turns there any "
                    + "more (until restart); its turns start it each time", runner.command(),
                    machine(request).isEmpty() ? "this machine" : "Worker " + machine(request), firstLine.toSeconds());
        }
        if (outcome == Outcome.NOTHING || outcome == Outcome.SILENT) {
            kept.close();
            return cancellation.isCancelled(); // not started on anything: the ordinary run does the turn
        }
        if (outcome == Outcome.DONE && kept.alive() && !cancellation.isCancelled()) {
            keep(request.sessionId(), kept);
        } else {
            kept.close();
        }
        return true;
    }

    /**
     * Starts the session's CLI ahead of its next turn (see {@link com.superagent.core.chat.AgentRunner#prewarmChat}),
     * unless one is kept for it already. It waits like any idle one, and is used if that turn comes in the same shape.
     */
    boolean prewarm(AgentRunRequest request, Runnable release) {
        if (unsupported.contains(machine(request)) || !request.images().isEmpty()) {
            return false;
        }
        synchronized (idleBySession) {
            Kept there = idleBySession.get(request.sessionId());
            if (there != null && there.alive()) {
                return false;
            }
        }
        Kept kept;
        try {
            kept = start(request, ClaudeWarmSessions.fingerprint(request));
        } catch (IOException | IllegalArgumentException e) {
            log.info("session {}: could not start {} ahead of the turn ({})", request.sessionId(), runner.command(),
                    e.getMessage());
            return false;
        }
        kept.release = release;
        log.info("session {}: started {} {} ahead of the turn", request.sessionId(), runner.command(), kept.process.pid());
        keep(request.sessionId(), kept);
        return true;
    }

    void closeAll() {
        List<Kept> all;
        synchronized (idleBySession) {
            all = new ArrayList<>(idleBySession.values());
            idleBySession.clear();
        }
        all.forEach(Kept::close);
        timer.shutdownNow();
    }

    int idleCount() {
        synchronized (idleBySession) {
            return idleBySession.size();
        }
    }

    /** Closes the idle ones on {@code worker} (it's full: v0.4 §5); how many. */
    int closeIdleOn(String worker) {
        List<Kept> closing = new ArrayList<>();
        synchronized (idleBySession) {
            idleBySession.values().removeIf(k -> {
                boolean on = worker.equals(k.worker);
                if (on) {
                    closing.add(k);
                }
                return on;
            });
        }
        closing.forEach(Kept::close);
        return closing.size();
    }

    private void keep(String sessionId, Kept kept) {
        kept.lastUsed = Instant.now();
        List<Kept> evicted = new ArrayList<>();
        synchronized (idleBySession) {
            Kept displaced = idleBySession.put(sessionId, kept);
            if (displaced != null && displaced != kept) {
                evicted.add(displaced); // started ahead while a turn ran on another: one per session
            }
            var it = idleBySession.values().iterator();
            while (idleBySession.size() > max && it.hasNext()) {
                evicted.add(it.next()); // least recently used first
                it.remove();
            }
        }
        evicted.forEach(Kept::close);
    }

    private void closeIdle() {
        Instant cutoff = Instant.now().minus(idle);
        List<Kept> expired = new ArrayList<>();
        synchronized (idleBySession) {
            idleBySession.values().removeIf(k -> {
                boolean gone = k.lastUsed.isBefore(cutoff) || !k.alive();
                if (gone) {
                    expired.add(k);
                }
                return gone;
            });
        }
        expired.forEach(Kept::close);
    }

    private Kept start(AgentRunRequest request, String fingerprint) throws IOException {
        String resumeId = request.isFirstTurn() ? null : runner.sessionOf(request);
        List<StagedFile> staged = new ArrayList<>(); // kept as long as the process is: the launcher removes them when it ends
        List<String> cmd = new ArrayList<>(runner.buildCommand(request, resumeId, staged));
        cmd.addAll(List.of("--input-format", "stream-json"));
        LaunchedProcess process = runner.launch(request, cmd, staged, Map.of());
        log.info("session {}: started kept {} {} ({})", request.sessionId(), runner.command(), process.pid(), String.join(" ", cmd));
        Kept kept = new Kept(process, fingerprint, ClaudeWarmSessions.instructions(request), McpGrants.tokenIn(request.mcpConfig()));
        com.superagent.core.workspace.WorkspaceRef ws = com.superagent.core.workspace.WorkspaceRef.of(request.workspaceDir());
        kept.worker = ws == null || ws.isLocal() ? null : ws.worker();
        return kept;
    }

    private static String machine(AgentRunRequest request) {
        com.superagent.core.workspace.WorkspaceRef ws = com.superagent.core.workspace.WorkspaceRef.of(request.workspaceDir());
        return ws == null || ws.isLocal() ? "" : ws.worker();
    }

    static String message(String prompt) throws IOException {
        ObjectNode message = JSON.createObjectNode();
        message.put("type", "user");
        ObjectNode inner = message.putObject("message");
        inner.put("role", "user");
        inner.putArray("content").addObject().put("type", "text").put("text", prompt == null ? "" : prompt);
        return JSON.writeValueAsString(message) + "\n";
    }

    private enum Outcome { DONE, NOTHING, SILENT, BROKEN }

    /** One kept CLI: its process, the reader of its output, and what it was started with. */
    private final class Kept {
        private final LaunchedProcess process;
        private final String fingerprint;
        private final String instructions;
        private final String token;
        private final BufferedReader out;
        private final OutputStream in;
        private final StringBuilder stderrTail = new StringBuilder();
        private boolean answeredBefore;
        private String conversation;
        /** What was opened for a CLI started ahead of its turn (its own MCP grant): let go once a turn begins. */
        private volatile Runnable release;
        private volatile Instant lastUsed = Instant.now();
        private volatile String worker;

        Kept(LaunchedProcess process, String fingerprint, String instructions, String token) {
            this.process = process;
            this.fingerprint = fingerprint;
            this.instructions = instructions;
            this.token = token;
            this.out = new BufferedReader(new InputStreamReader(process.stdout(), StandardCharsets.UTF_8));
            this.in = process.stdin();
            Thread stderr = new Thread(() -> JsonLineCliRunner.drain(process.stderr(), stderrTail), "kept-stderr-" + process.pid());
            stderr.setDaemon(true);
            stderr.start();
        }

        boolean alive() {
            return process.alive();
        }

        Outcome turn(AgentRunRequest request, AgentEventSink sink, Cancellation cancellation) {
            long[] seq = {0};
            String current = McpGrants.tokenIn(request.mcpConfig());
            if (grants != null && token != null && current != null) {
                grants.standIn(token, current); // the token it started with answers for this turn's grant
            }
            letGo(); // started ahead: its own grant goes, so the token it holds answers only as this turn's
            cancellation.onCancel(this::close);
            ScheduledFuture<?> deadline = timer.schedule(this::close, runner.timeoutSeconds(), TimeUnit.SECONDS);
            boolean[] heard = {answeredBefore};
            java.util.concurrent.atomic.AtomicBoolean silenced = new java.util.concurrent.atomic.AtomicBoolean();
            ScheduledFuture<?> silence = answeredBefore ? null : timer.schedule(() -> {
                if (!heard[0]) {
                    silenced.set(true); // whatever it says once its input is closed, it didn't answer the message
                    close();
                }
            }, firstLine.toMillis(), TimeUnit.MILLISECONDS);
            JsonLineCliRunner.LineParser parser = runner.newParser();
            boolean said = false;
            try {
                in.write(message(request.prompt()).getBytes(StandardCharsets.UTF_8));
                in.flush();
                if (conversation != null) {
                    // Already running: the turn starts now (its timing counts no start).
                    emit(sink, request, seq, AgentEventType.SYSTEM, conversation);
                }
                String line;
                while ((line = out.readLine()) != null) {
                    if (silenced.get()) {
                        return Outcome.SILENT;
                    }
                    heard[0] = true;
                    if (line.isBlank()) {
                        continue;
                    }
                    for (JsonLineCliRunner.Line l : parser.parse(line)) {
                        if (l.type() == AgentEventType.SYSTEM) {
                            conversation = l.payload();
                            runner.rememberSession(request, l.payload());
                        } else {
                            said = true;
                        }
                        emit(sink, request, seq, l.type(), l.payload());
                        if (l.type() == AgentEventType.RESULT || l.type() == AgentEventType.ERROR) {
                            answeredBefore = true;
                            return Outcome.DONE; // the CLI waits for the next message
                        }
                    }
                }
                if (silenced.get() || !heard[0]) {
                    return cancellation.isCancelled() ? Outcome.NOTHING : Outcome.SILENT;
                }
                if (!said) {
                    return Outcome.NOTHING;
                }
                if (!cancellation.isCancelled()) {
                    String why;
                    synchronized (stderrTail) {
                        why = stderrTail.toString().strip();
                    }
                    emit(sink, request, seq, AgentEventType.ERROR, deadline.isDone()
                            ? runner.command() + " timed out after " + runner.timeoutSeconds() + "s"
                            : runner.command() + " exited before finishing" + (why.isEmpty() ? "" : ": " + why));
                }
                return Outcome.BROKEN;
            } catch (IOException e) {
                if (!said) {
                    return silenced.get() && !cancellation.isCancelled() ? Outcome.SILENT : Outcome.NOTHING;
                }
                if (!cancellation.isCancelled()) {
                    emit(sink, request, seq, AgentEventType.ERROR, runner.command() + " run failed: " + e.getMessage());
                }
                return Outcome.BROKEN;
            } finally {
                deadline.cancel(false);
                if (silence != null) {
                    silence.cancel(false);
                }
                cancellation.onCancel(null);
                if (grants != null && token != null) {
                    grants.release(token);
                }
                if (said) {
                    // Each result reports that turn's own use (Qoder CN's credits; unlike Claude Code's running totals).
                    Tokens.emit(sink, request.sessionId(), seq[0] + 1, parser.tokens(JsonLineCliRunner.modelOf(request)));
                }
            }
        }

        void letGo() {
            Runnable r = release;
            release = null;
            if (r != null) {
                r.run();
            }
        }

        void close() {
            letGo();
            try {
                in.close(); // the CLI ends when its input does
            } catch (IOException ignored) {
                // already gone
            }
            try {
                process.terminate(Duration.ofSeconds(2));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.kill();
            }
        }
    }

    private static void emit(AgentEventSink sink, AgentRunRequest request, long[] seq, AgentEventType type, String payload) {
        sink.emit(new AgentEvent(request.sessionId(), null, seq[0]++, type, payload, Instant.now()));
    }
}
