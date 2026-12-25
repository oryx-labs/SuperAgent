package com.superagent.runtime.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.chat.AgentEvent;
import com.superagent.core.chat.AgentEventSink;
import com.superagent.core.chat.AgentEventType;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.Cancellation;
import com.superagent.core.process.StagedFile;
import com.superagent.runtime.mcp.McpGrants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps a conversation's Claude Code running between its turns. Starting the CLI (Node, MCP connections, reloading
 * the conversation) takes seconds on every turn; a kept one reads the next message from stdin
 * ({@code --input-format stream-json}) and answers at once. One per session, closed after it sits idle, when the
 * pool is full, or as soon as anything it was started with changes (model, key, prompt, tools, connectors).
 *
 * <p>The MCP token is fixed when the CLI starts, but grants are per turn: during a turn the CLI's token stands in for
 * that turn's grant ({@link McpGrants#standIn}), and between turns it stands for nothing.
 *
 * <p>Whatever can't be done kept (it fails to start, the conversation is gone, the user stops the turn) falls back to,
 * or leaves the next turn to, an ordinary run; nothing here changes what a turn does, only how fast it starts.
 */
final class ClaudeWarmSessions {

    private static final Logger log = LoggerFactory.getLogger(ClaudeWarmSessions.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String NO_CONVERSATION = "No conversation found with session ID";

    private final ClaudeCliAgentRunner runner;
    private final McpGrants grants; // null in tests without MCP
    private final Duration idle;
    private final int max;
    /** Idle kept CLIs by session, least recently used first; a CLI is taken out while it runs a turn. */
    private final Map<String, Kept> idleBySession = new LinkedHashMap<>(16, 0.75f, true);
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "claude-kept");
        t.setDaemon(true);
        return t;
    });

    ClaudeWarmSessions(ClaudeCliAgentRunner runner, McpGrants grants, Duration idle, int max) {
        this.runner = runner;
        this.grants = grants;
        this.idle = idle;
        this.max = Math.max(1, max);
        timer.scheduleWithFixedDelay(this::closeIdle, 30, 30, TimeUnit.SECONDS);
    }

    /**
     * Runs the turn on the session's kept CLI, starting one if needed. False when nothing was done, so the caller
     * runs the turn the ordinary way.
     */
    boolean run(AgentRunRequest request, AgentEventSink sink, Cancellation cancellation) {
        String fingerprint = fingerprint(request);
        Kept kept;
        synchronized (idleBySession) {
            kept = idleBySession.remove(request.sessionId());
        }
        String stale = kept == null ? null : stale(kept.alive(), kept.fingerprint, kept.instructions, fingerprint, request);
        if (stale != null) {
            log.info("session {}: kept claude {} can't take this turn ({}); starting another",
                    request.sessionId(), kept.pid(), stale);
            kept.close();
            kept = null;
        }
        if (kept == null) {
            try {
                kept = start(request, fingerprint);
            } catch (IOException e) {
                log.warn("session {}: could not keep claude running ({}); running the turn the ordinary way",
                        request.sessionId(), e.getMessage());
                return false;
            }
        } else {
            log.info("session {}: reusing kept claude {}", request.sessionId(), kept.pid());
        }
        Outcome outcome = kept.turn(request, sink, cancellation);
        if (outcome == Outcome.NOTHING && !cancellation.isCancelled()) {
            kept.close(); // e.g. the conversation to resume is gone: the ordinary run knows what to do about it
            return false;
        }
        if (outcome == Outcome.DONE && kept.alive() && !cancellation.isCancelled()) {
            keep(request.sessionId(), kept);
        } else {
            kept.close();
        }
        return true;
    }

    void closeAll() {
        List<Kept> all;
        synchronized (idleBySession) {
            all = new ArrayList<>(idleBySession.values());
            idleBySession.clear();
        }
        timer.shutdownNow();
        long started = System.nanoTime();
        if (all.isEmpty()) {
            log.info("shutdown: claude kept sessions: none (0 ms)");
            return;
        }
        log.info("shutdown: closing {} claude kept session(s)", all.size());
        // Close independent sessions together, with a shared deadline so a stuck process cannot
        // extend shutdown by the per-process timeout for every conversation.
        var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        var futures = all.stream().map(kept -> executor.submit(() -> {
            long oneStarted = System.nanoTime();
            try {
                kept.closeForShutdown();
            } finally {
                log.info("shutdown: claude session pid={} closed in {} ms", kept.pid(),
                        java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - oneStarted));
            }
        })).toList();
        executor.shutdown();
        try {
            if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
                log.warn("shutdown: claude session cleanup exceeded 3000 ms; forcing remaining processes to stop");
                for (int i = 0; i < futures.size(); i++) {
                    if (!futures.get(i).isDone()) {
                        all.get(i).process.kill();
                        futures.get(i).cancel(true);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            all.forEach(kept -> kept.process.kill());
        } finally {
            executor.shutdownNow();
            log.info("shutdown: claude kept sessions finished in {} ms",
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        }
    }

    int idleCount() {
        synchronized (idleBySession) {
            return idleBySession.size();
        }
    }

    private void keep(String sessionId, Kept kept) {
        kept.lastUsed = Instant.now();
        List<Kept> evicted = new ArrayList<>();
        synchronized (idleBySession) {
            idleBySession.put(sessionId, kept);
            var it = idleBySession.values().iterator();
            while (idleBySession.size() > max && it.hasNext()) {
                evicted.add(it.next()); // least recently used first
                it.remove();
            }
        }
        evicted.forEach(Kept::close);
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
        if (!closing.isEmpty()) {
            log.info("Worker {} is full: closed {} idle kept claude", worker, closing.size());
        }
        return closing.size();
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
        // Its settings and MCP config stay as long as the kept process does: the launcher removes them when it ends.
        StagedFile settings = ClaudeCliAgentRunner.runSettings(request);
        StagedFile mcp = ClaudeCliAgentRunner.mcpConfig(request);
        List<String> cmd = runner.buildCommand(request, mcp == null ? null : mcp.path(),
                settings == null ? null : settings.path(), true);
        com.superagent.core.process.LaunchedProcess process = runner.launch(cmd, request, settings, mcp);
        log.info("session {}: started kept claude {} (cwd={}, model={})", request.sessionId(), process.pid(),
                request.workspaceDir(), request.model());
        Kept kept = new Kept(process, fingerprint, instructions(request), McpGrants.tokenIn(request.mcpConfig()), request.sessionId());
        com.superagent.core.workspace.WorkspaceRef ws = com.superagent.core.workspace.WorkspaceRef.of(request.workspaceDir());
        kept.worker = ws == null || ws.isLocal() ? null : ws.worker();
        return kept;
    }

    /**
     * What the CLI was started with, except what differs from turn to turn by design: the message, the memory a
     * conversation starts from, whether it's resuming, and SuperAgent's own MCP token (it stands in for each turn's).
     */
    /**
     * Why a kept CLI can't take this turn, or null when it can. Its instructions came with the turn it started on and
     * stay with it, so a turn that sends none (every turn after a conversation's first) is no change; only different
     * ones are.
     */
    static String stale(boolean alive, String keptFingerprint, String keptInstructions, String fingerprint,
                        AgentRunRequest request) {
        if (!alive) {
            return "it exited";
        }
        if (!keptFingerprint.equals(fingerprint)) {
            return "the run changed: model, tools, workspace, connectors or key";
        }
        String now = instructions(request);
        return now != null && !now.equals(keptInstructions) ? "its instructions changed" : null;
    }

    /** A digest of the turn's instructions, null when it sends none. */
    static String instructions(AgentRunRequest request) {
        return request.systemPrompt() == null ? null : digest(request.systemPrompt());
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String fingerprint(AgentRunRequest request) {
        StringBuilder sb = new StringBuilder();
        // Not the instructions: a conversation sends them with its first turn only (see stale).
        sb.append(request.workspaceDir()).append('\n').append(request.model()).append('\n').append(request.effort()).append('\n')
                .append(request.allowedTools()).append('\n')
                .append(request.skipPermissions()).append('\n').append(!request.images().isEmpty()).append('\n')
                .append(request.addDirs()).append('\n')
                .append(request.egressDomain() == null ? "" : request.egressDomain()).append('\n');
        String token = McpGrants.tokenIn(request.mcpConfig());
        String mcp = request.mcpConfig() == null ? "" : request.mcpConfig();
        sb.append(token == null ? mcp : mcp.replace(token, "")).append('\n');
        var c = request.credential();
        if (c != null) {
            sb.append(c.baseUrl()).append('\n').append(c.bearer()).append('\n').append(c.apiKey());
        }
        return digest(sb.toString()); // never keep a key around in clear
    }

    private enum Outcome { DONE, NOTHING, BROKEN }

    /** One kept CLI: its process, the turn-by-turn reader of its output, and what it was started with. */
    private final class Kept {
        private final com.superagent.core.process.LaunchedProcess process;
        private final String fingerprint;
        private final String instructions;
        private final String token;
        private final BufferedReader out;
        private final OutputStream in;
        private final StringBuilder stderrTail = new StringBuilder();
        private String conversation;
        private volatile Instant lastUsed = Instant.now();
        /** The Worker it runs on; null when not on one. */
        private volatile String worker;

        Kept(com.superagent.core.process.LaunchedProcess process, String fingerprint, String instructions, String token,
             String sessionId) {
            this.process = process;
            this.fingerprint = fingerprint;
            this.instructions = instructions;
            this.token = token;
            this.out = new BufferedReader(new InputStreamReader(process.stdout(), StandardCharsets.UTF_8));
            this.in = process.stdin();
            Thread stderr = new Thread(() -> runner.drainStderr(process.stderr(), sessionId, stderrTail),
                    "claude-kept-stderr-" + sessionId);
            stderr.setDaemon(true);
            stderr.start();
        }

        long pid() {
            return process.pid();
        }

        boolean alive() {
            return process.alive();
        }

        Outcome turn(AgentRunRequest request, AgentEventSink sink, Cancellation cancellation) {
            AtomicLong seq = new AtomicLong();
            String standing = token;
            String current = McpGrants.tokenIn(request.mcpConfig());
            if (grants != null && standing != null && current != null) {
                grants.standIn(standing, current);
            }
            cancellation.onCancel(this::close);
            ScheduledFuture<?> deadline = timer.schedule(this::close, runner.timeoutSeconds(), TimeUnit.SECONDS);
            ClaudeStreamParser parser = new ClaudeStreamParser();
            boolean said = false;
            try {
                in.write(message(request).getBytes(StandardCharsets.UTF_8));
                in.flush();
                if (conversation != null) {
                    // Already running: the turn starts now (this is also when its timing stops counting the start).
                    sink.emit(event(request, seq, AgentEventType.SYSTEM, conversation));
                }
                String line;
                while ((line = out.readLine()) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    Optional<ClaudeStreamParser.ParsedEvent> parsed = parser.parse(line);
                    if (parsed.isEmpty()) {
                        continue;
                    }
                    ClaudeStreamParser.ParsedEvent e = parsed.get();
                    if (e.type() == AgentEventType.ERROR && !said && e.payload().contains(NO_CONVERSATION)) {
                        return Outcome.NOTHING;
                    }
                    if (e.type() == AgentEventType.SYSTEM) {
                        conversation = e.payload();
                    } else {
                        said = true;
                    }
                    for (String denial : e.permissionDenials()) {
                        sink.emit(event(request, seq, AgentEventType.TOOL_RESULT, "Permission denied: " + denial));
                    }
                    sink.emit(event(request, seq, e.type(), e.payload()));
                    if (e.usage() != null) {
                        runner.emitUsage(request, sink, seq, e.usage());
                    }
                    if (e.type() == AgentEventType.RESULT || e.type() == AgentEventType.ERROR) {
                        return Outcome.DONE; // the turn is over; the CLI waits for the next message
                    }
                }
                // The CLI exited mid-turn.
                if (!said) {
                    return Outcome.NOTHING;
                }
                if (!cancellation.isCancelled()) {
                    String why;
                    synchronized (stderrTail) {
                        why = stderrTail.toString().strip();
                    }
                    sink.emit(event(request, seq, AgentEventType.ERROR, deadline.isDone()
                            ? "Agent timed out after " + runner.timeoutSeconds() + "s"
                            : "claude exited before finishing" + (why.isEmpty() ? "" : ": " + why)));
                }
                return Outcome.BROKEN;
            } catch (IOException e) {
                if (!said) {
                    return Outcome.NOTHING;
                }
                if (!cancellation.isCancelled()) {
                    sink.emit(event(request, seq, AgentEventType.ERROR, "Agent run failed: " + e.getMessage()));
                }
                return Outcome.BROKEN;
            } finally {
                deadline.cancel(false);
                cancellation.onCancel(null);
                if (grants != null && standing != null) {
                    grants.release(standing);
                }
                if (said) {
                    runner.emitUnreported(request, sink, seq, parser, conversation);
                }
            }
        }

        private String message(AgentRunRequest request) throws IOException {
            if (!request.images().isEmpty()) {
                return runner.stdinMessage(request);
            }
            ObjectNode message = JSON.createObjectNode();
            message.put("type", "user");
            ObjectNode inner = message.putObject("message");
            inner.put("role", "user");
            inner.putArray("content").addObject().put("type", "text").put("text", request.prompt() == null ? "" : request.prompt());
            return JSON.writeValueAsString(message) + "\n";
        }

        void close() {
            closeWithTimeout(java.time.Duration.ofSeconds(2));
        }

        void closeForShutdown() {
            closeWithTimeout(java.time.Duration.ofMillis(500));
        }

        private void closeWithTimeout(java.time.Duration grace) {
            try {
                in.close(); // the CLI ends when its input does
            } catch (IOException ignored) {
                // already gone
            }
            try {
                process.terminate(grace);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.kill();
            }
        }
    }

    private static AgentEvent event(AgentRunRequest request, AtomicLong seq, AgentEventType type, String payload) {
        return new AgentEvent(request.sessionId(), null, seq.getAndIncrement(), type, payload, Instant.now());
    }
}
