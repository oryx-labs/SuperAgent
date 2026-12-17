package com.superagent.runtime.cli;

import com.superagent.core.chat.AgentEventType;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.Cancellation;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.usage.TokenUsage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Qoder CN's conversation CLI stays running between turns, through a fake {@code qoderclicn} reading stdin. */
class StreamJsonKeptSessionsTest {

    @TempDir
    Path dir;

    private QoderCliAgentRunner runner;

    @AfterEach
    void stop() {
        if (runner != null) {
            runner.closeKept();
        }
        TenantContext.clear();
    }

    /**
     * Logs each start; kept (stream-json input), answers every stdin line with its pid and that turn's credits, as
     * the real CLI's result does (checked: 1.11 then 1.18 for two short turns, not a running total). {@code silent}: reads its input to the end before saying a word.
     */
    private Path fake(boolean silent) throws Exception {
        Path fake = dir.resolve(silent ? "silent-qoder" : "qoderclicn");
        Files.writeString(fake, String.join("\n",
                "#!/bin/sh",
                "echo \"start $$ $*\" >> '" + dir.resolve("starts.log") + "'",
                silent ? "cat > /dev/null" : ":",
                "echo '{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"q1\"}'",
                "case \"$*\" in",
                "  *'--input-format stream-json'*) n=0; while read line; do n=$((n+1));",
                "    echo '{\"type\":\"result\",\"is_error\":false,\"result\":\"pid '$$'\",\"session_id\":\"q1\",\"usage\":{},"
                        + "\"modelUsage\":{\"auto\":{\"inputTokens\":0,\"outputTokens\":0,\"credits\":'$((n+1))'}}}'",
                "  done ;;",
                "  *) cat > /dev/null; echo '{\"type\":\"result\",\"is_error\":false,\"result\":\"one-shot '$$'\",\"usage\":{},"
                        + "\"modelUsage\":{\"auto\":{\"inputTokens\":0,\"outputTokens\":0,\"credits\":2}}}' ;;",
                "esac", ""));
        fake.toFile().setExecutable(true);
        return fake;
    }

    private AgentRunRequest turn(String agentSessionId) {
        return turn(agentSessionId, "persona");
    }

    /** {@code instructions}: what the conversation sends with its first turn only (null after). */
    private AgentRunRequest turn(String agentSessionId, String instructions) {
        // On the employee's own computer: the CLI's own sign-in there, no company key.
        return new AgentRunRequest("s1", agentSessionId, dir.toString(), "hello", null, List.of(), false, null, instructions,
                List.of(), null, null, null, List.of(), null, true);
    }

    private List<String> replies = new ArrayList<>();
    private List<Double> credits = new ArrayList<>();

    private void chat(String agentSessionId) {
        chat(turn(agentSessionId));
    }

    private void chat(AgentRunRequest request) {
        runner.runChat(request, e -> {
            if (e.type() == AgentEventType.RESULT) {
                replies.add(e.payload());
            } else if (e.type() == AgentEventType.TOKENS) {
                Tokens.parse(e.payload()).stream().map(TokenUsage::credits).forEach(credits::add);
            }
        }, new Cancellation());
    }

    @Test
    void aConversationsTurnsShareOneCliAndEachIsBilledItsOwnCredits() throws Exception {
        TenantContext.set("acme");
        runner = new QoderCliAgentRunner(fake(false).toString(), 30);
        runner.keepOverStreamJson(null, Duration.ofSeconds(10));

        chat((String) null);
        chat("q1");
        chat("q1");

        assertThat(replies).hasSize(3).allMatch(r -> r.equals(replies.get(0)) && r.startsWith("pid")); // one process
        assertThat(credits).containsExactly(2.0, 3.0, 4.0); // each turn's own, as reported
        assertThat(Files.readAllLines(dir.resolve("starts.log"))).singleElement()
                .satisfies(l -> assertThat(l).contains("--input-format stream-json"));
    }

    /**
     * A conversation sends its instructions with the first turn only: the turns after, which send none, go on the CLI
     * started with them. Different instructions (the agent was edited) need one started with those.
     */
    @Test
    void turnsThatSendNoInstructionsStayOnTheCliStartedWithThem() throws Exception {
        TenantContext.set("acme");
        runner = new QoderCliAgentRunner(fake(false).toString(), 30);
        runner.keepOverStreamJson(null, Duration.ofSeconds(10));

        chat(turn(null, "persona"));
        chat(turn("q1", null));
        chat(turn("q1", null));
        assertThat(Files.readAllLines(dir.resolve("starts.log"))).hasSize(1);

        chat(turn("q1", "a new persona"));
        assertThat(Files.readAllLines(dir.resolve("starts.log"))).hasSize(2);
        assertThat(replies).hasSize(4);
    }

    /**
     * Started while the person types: the message then goes on that CLI. What was opened for it is let go once, when
     * the turn begins; asking again while it waits starts nothing more.
     */
    @Test
    void aCliStartedAheadTakesTheTurnThatFollows() throws Exception {
        TenantContext.set("acme");
        runner = new QoderCliAgentRunner(fake(false).toString(), 30);
        runner.keepOverStreamJson(null, Duration.ofSeconds(10));
        java.util.concurrent.atomic.AtomicInteger released = new java.util.concurrent.atomic.AtomicInteger();

        assertThat(runner.prewarmChat(turn("q1", "persona"), released::incrementAndGet)).isTrue();
        assertThat(runner.prewarmChat(turn("q1", "persona"), released::incrementAndGet)).as("one is waiting").isFalse();
        assertThat(released).as("the second had nothing to hold").hasValue(1);

        chat(turn("q1", "persona"));
        chat(turn("q1", null));
        assertThat(Files.readAllLines(dir.resolve("starts.log"))).hasSize(1);
        assertThat(replies).hasSize(2).allMatch(r -> r.equals(replies.get(0)));
        assertThat(released).as("let go when the turn began, once").hasValue(2);
    }

    /**
     * A CLI that doesn't answer a message on stdin costs one wait: that turn and the next run the ordinary way.
     * The wait has to outlast the CLI's own start (a few hundred ms on a loaded machine), or the kept process is killed
     * before it has even logged its start and the sequence under test never happens.
     */
    @Test
    void aCliThatSaysNothingToItsStdinMessageIsNotKeptAgain() throws Exception {
        TenantContext.set("acme");
        runner = new QoderCliAgentRunner(fake(true).toString(), 30);
        runner.keepOverStreamJson(null, Duration.ofSeconds(3));

        chat((String) null);
        chat("q1");

        assertThat(replies).hasSize(2).allMatch(r -> r.startsWith("one-shot"));
        List<String> starts = Files.readAllLines(dir.resolve("starts.log"));
        assertThat(starts).hasSize(3);
        assertThat(starts.get(0)).contains("--input-format stream-json");
        assertThat(starts.subList(1, 3)).noneMatch(l -> l.contains("--input-format"));
    }
}
