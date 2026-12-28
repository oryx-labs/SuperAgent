package com.superagent.runtime.cli;

import com.superagent.core.chat.AgentEvent;
import com.superagent.core.chat.AgentEventType;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.Cancellation;
import com.superagent.core.chat.RunCredential;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Drives the kept-session pool against a fake {@code kimi} that speaks ACP on stdio: the first turn starts the CLI,
 * the second answers on the very same process, and a CLI that can't speak ACP leaves the turn to the ordinary run.
 */
class AcpKeptSessionsTest {

    @Test
    void theSecondTurnIsAnsweredByTheVerySameProcess(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("stdin.log");
        Path fake = dir.resolve("kimi");
        Files.writeString(fake, fakeAgentScript(log));
        fake.toFile().setExecutable(true);
        KimiCliAgentRunner runner = new KimiCliAgentRunner(fake.toString(), 20);
        AcpKeptSessions pool = new AcpKeptSessions(new KimiCliAgentRunner.KimiProfile(runner), null, Duration.ofMinutes(1), 4);

        List<AgentEvent> first = new ArrayList<>();
        assertThat(pool.run(request(dir, "s1", null, "hi"), first::add, new Cancellation())).isTrue();
        assertThat(first).extracting(AgentEvent::type).contains(AgentEventType.SYSTEM, AgentEventType.TEXT, AgentEventType.RESULT);
        assertThat(first.stream().filter(e -> e.type() == AgentEventType.RESULT).map(AgentEvent::payload))
                .containsExactly("hello there");

        List<AgentEvent> second = new ArrayList<>();
        assertThat(pool.run(request(dir, "s1", null, "again"), second::add, new Cancellation())).isTrue();
        assertThat(second.stream().filter(e -> e.type() == AgentEventType.RESULT).map(AgentEvent::payload))
                .containsExactly("hello there");

        String stdin = Files.readString(log);
        assertThat(count(stdin, "\"method\":\"initialize\"")).isEqualTo(1); // started once, kept between turns
        assertThat(count(stdin, "\"method\":\"session/prompt\"")).isEqualTo(2);
        assertThat(pool.idleCount()).isEqualTo(1);
        pool.closeAll();
        assertThat(pool.idleCount()).isZero();
    }

    /** A full Worker closes what idles on it to make room; one kept here or on another machine stays. */
    @Test
    void aFullWorkerClosesTheIdleOnesKeptOnIt(@TempDir Path dir) throws Exception {
        Path fake = dir.resolve("kimi");
        Files.writeString(fake, fakeAgentScript(dir.resolve("stdin.log")));
        fake.toFile().setExecutable(true);
        AcpKeptSessions pool = new AcpKeptSessions(new KimiCliAgentRunner.KimiProfile(new KimiCliAgentRunner(fake.toString(), 20)),
                null, Duration.ofMinutes(1), 4);

        assertThat(pool.run(request(dir, "s1", null, "hi"), e -> { }, new Cancellation())).isTrue();
        assertThat(pool.closeIdleOn("w-1")).isZero();
        assertThat(pool.idleCount()).isEqualTo(1);
        assertThat(pool.closeIdleOn(com.superagent.core.workspace.WorkspaceRef.LOCAL)).isEqualTo(1);
        assertThat(pool.idleCount()).isZero();
        pool.closeAll();
    }

    /**
     * A conversation's CLI started again (it was closed while idle) loads the conversation it had: what the load
     * replays was said in earlier turns and is not shown again, and the memory isn't sent a second time.
     */
    @Test
    void aConversationPickedUpAgainShowsOnlyThisTurn(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("stdin.log");
        Path fake = dir.resolve("kimi");
        Files.writeString(fake, fakeAgentScript(log));
        fake.toFile().setExecutable(true);
        KimiCliAgentRunner runner = new KimiCliAgentRunner(fake.toString(), 20);
        String session = "s-" + java.util.UUID.randomUUID();
        String company = "c-" + java.util.UUID.randomUUID();

        AcpKeptSessions before = new AcpKeptSessions(new KimiCliAgentRunner.KimiProfile(runner), null, Duration.ofMinutes(1), 4);
        com.superagent.core.tenant.TenantContext.call(company,
                () -> before.run(request(dir, session, null, "hi"), e -> { }, new Cancellation()));
        before.closeAll();

        AcpKeptSessions after = new AcpKeptSessions(new KimiCliAgentRunner.KimiProfile(runner), null, Duration.ofMinutes(1), 4);
        List<AgentEvent> events = new ArrayList<>();
        assertThat(com.superagent.core.tenant.TenantContext.call(company,
                () -> after.run(request(dir, session, "earlier", "again"), events::add, new Cancellation()))).isTrue();
        after.closeAll();

        assertThat(events).extracting(AgentEvent::payload).doesNotContain("old words");
        assertThat(events.stream().filter(e -> e.type() == AgentEventType.RESULT).map(AgentEvent::payload))
                .containsExactly("hello there");
        String stdin = Files.readString(log);
        assertThat(stdin).contains("\"method\":\"session/load\"").contains("\"sessionId\":\"sess-kimi-1\"");
        assertThat(count(stdin, "You are terse.")).as("the memory goes with the first prompt only").isEqualTo(1);
    }

    @Test
    void aCliWithoutAcpLeavesTheTurnToTheOrdinaryRun(@TempDir Path dir) throws Exception {
        Path fake = dir.resolve("kimi");
        Files.writeString(fake, "#!/usr/bin/env node\nprocess.exit(1);\n");
        fake.toFile().setExecutable(true);
        KimiCliAgentRunner runner = new KimiCliAgentRunner(fake.toString(), 5);
        AcpKeptSessions pool = new AcpKeptSessions(new KimiCliAgentRunner.KimiProfile(runner), null, Duration.ofMinutes(1), 4);

        assertThat(pool.run(request(dir, "s1", null, "hi"), events -> { }, new Cancellation())).isFalse();
    }

    @Test
    void qwenUsageInMessageMetaIsReportedForEachModelCall(@TempDir Path dir) throws Exception {
        Path fake = dir.resolve("qwen");
        Files.writeString(fake, """
                #!/usr/bin/env node
                const readline = require('readline');
                const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
                function send(obj) { process.stdout.write(JSON.stringify(obj) + '\\n'); }
                rl.on('line', (line) => {
                  if (!line.trim()) return;
                  let msg; try { msg = JSON.parse(line); } catch { return; }
                  if (msg.method === 'initialize') {
                    send({ jsonrpc: '2.0', id: msg.id, result: { protocolVersion: 1, agentCapabilities: {} } });
                  } else if (msg.method === 'session/new') {
                    send({ jsonrpc: '2.0', id: msg.id, result: { sessionId: 'sess-qwen-1' } });
                  } else if (msg.method === 'session/prompt') {
                    send({ jsonrpc: '2.0', method: 'session/update', params: { update: {
                      sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'a' },
                      _meta: { usage: { inputTokens: 100, outputTokens: 8, totalTokens: 108, cachedReadTokens: 40 } } } } });
                    send({ jsonrpc: '2.0', method: 'session/update', params: { update: {
                      sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'b' },
                      _meta: { usage: { inputTokens: 50, outputTokens: 2, totalTokens: 52, cachedReadTokens: 10 } } } } });
                    send({ jsonrpc: '2.0', id: msg.id, result: { stopReason: 'end_turn' } });
                  }
                });
                """);
        fake.toFile().setExecutable(true);
        QwenCliAgentRunner runner = new QwenCliAgentRunner(fake.toString(), 20);
        AcpKeptSessions pool = new AcpKeptSessions(new QwenAcpProfile(runner), null, Duration.ofMinutes(1), 4);
        List<AgentEvent> events = new ArrayList<>();
        AgentRunRequest req = new AgentRunRequest("sq", null, dir.toString(), "hi", "qwen3.8-max", List.of(), false, null, null)
                .withCredential(new RunCredential("c1", "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-test", false));
        assertThat(pool.run(req, events::add, new Cancellation())).isTrue();
        pool.closeAll();

        List<AgentEvent> tokens = events.stream().filter(e -> e.type() == AgentEventType.TOKENS).toList();
        assertThat(tokens).hasSize(2);
        assertThat(Tokens.parse(tokens.get(0).payload())).singleElement()
                .satisfies(u -> {
                    assertThat(u.model()).isEqualTo("qwen3.8-max");
                    assertThat(u.input()).isEqualTo(60);
                    assertThat(u.cacheRead()).isEqualTo(40);
                    assertThat(u.output()).isEqualTo(8);
                });
        assertThat(Tokens.parse(tokens.get(1).payload())).singleElement()
                .satisfies(u -> {
                    assertThat(u.input()).isEqualTo(40);
                    assertThat(u.cacheRead()).isEqualTo(10);
                    assertThat(u.output()).isEqualTo(2);
                });
    }

    @Test
    void acpErrorsKeepTheirHiddenDetail() {
        var nodes = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance;
        var withDetails = nodes.objectNode();
        withDetails.putObject("error").put("code", -32603).put("message", "Internal error")
                .putObject("data").put("details", "400 model not found: Qwen3.5-Plus");
        assertThat(AcpKeptSessions.rpcError(withDetails))
                .isEqualTo("Internal error (400 model not found: Qwen3.5-Plus)");

        var plain = nodes.objectNode();
        plain.putObject("error").put("code", -32603).put("message", "Internal error");
        assertThat(AcpKeptSessions.rpcError(plain)).isEqualTo("Internal error");

        var objectData = nodes.objectNode();
        objectData.putObject("error").put("code", -32603).put("message", "Internal error")
                .putObject("data").put("errorKind", "internal");
        assertThat(AcpKeptSessions.rpcError(objectData)).isEqualTo("Internal error ({\"errorKind\":\"internal\"})");
    }

    private static AgentRunRequest request(Path dir, String session, String agentSession, String prompt) {
        return new AgentRunRequest(session, agentSession, dir.toString(), prompt, "kimi-k3", List.of(), false, null, "You are terse.")
                .withCredential(new RunCredential("c1", "https://api.moonshot.cn/v1", "sk-test", false));
    }

    private static int count(String haystack, String needle) {
        int n = 0, at = 0;
        while ((at = haystack.indexOf(needle, at)) >= 0) {
            n++;
            at += needle.length();
        }
        return n;
    }

    /** A stand-in {@code kimi} speaking ACP on stdio, recording every stdin line. */
    private static String fakeAgentScript(Path log) {
        return """
                #!/usr/bin/env node
                const fs = require('fs');
                const readline = require('readline');
                const logPath = %s;
                const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
                function send(obj) { process.stdout.write(JSON.stringify(obj) + '\\n'); }
                rl.on('line', (line) => {
                  if (!line.trim()) return;
                  fs.appendFileSync(logPath, line + '\\n');
                  let msg; try { msg = JSON.parse(line); } catch { return; }
                  if (msg.method === 'initialize') {
                    send({ jsonrpc: '2.0', id: msg.id, result: { protocolVersion: 1, agentCapabilities: {} } });
                  } else if (msg.method === 'session/new') {
                    send({ jsonrpc: '2.0', id: msg.id, result: { sessionId: 'sess-kimi-1' } });
                  } else if (msg.method === 'session/load') {
                    send({ jsonrpc: '2.0', method: 'session/update', params: {
                      update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'old words' } } } });
                    send({ jsonrpc: '2.0', id: msg.id, result: null });
                  } else if (msg.method === 'session/prompt') {
                    send({ jsonrpc: '2.0', method: 'session/update', params: {
                      update: { sessionUpdate: 'agent_message_chunk',
                        content: { type: 'text', text: 'hello there' } } } });
                    send({ jsonrpc: '2.0', id: msg.id, result: { stopReason: 'end_turn' } });
                  }
                });
                """.formatted("'" + log.toString().replace("\\", "\\\\").replace("'", "\\'") + "'");
    }
}
