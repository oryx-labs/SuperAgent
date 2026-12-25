package com.superagent.agent.memory;

import com.superagent.agent.log.AgentLogService;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentSessionState;
import com.superagent.core.agent.AgentSessionStateStore;
import com.superagent.core.agent.AgentStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** When an agent gives up on its session: ten real failures in a row; network trouble never counts. */
class SessionFailureTest {

    private static final class InMemorySessions implements AgentSessionStateStore {
        final Map<String, AgentSessionState> rows = new HashMap<>();
        final Map<String, Instant> deletedAt = new HashMap<>();
        @Override public Optional<AgentSessionState> find(String id) {
            return deletedAt.containsKey(id) ? Optional.empty() : Optional.ofNullable(rows.get(id));
        }
        @Override public AgentSessionState save(AgentSessionState s) {
            deletedAt.remove(s.agentId());
            rows.put(s.agentId(), s);
            return s;
        }
        @Override public void softDelete(String id, String by, String reason, Instant at) {
            if (rows.containsKey(id)) deletedAt.putIfAbsent(id, at);
        }
    }

    private final InMemorySessions sessions = new InMemorySessions();
    private final AgentMemoryService memory = new AgentMemoryService(null, null, sessions, null, null, null, null, null, null,
            List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
    private final Agent agent = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, Instant.now(), Instant.now());

    @Test
    void networkTroubleIsNotTheSessionsFault() {
        assertThat(SessionHealth.isTransient("API Error: 503 Service Unavailable")).isTrue();
        assertThat(SessionHealth.isTransient("fetch failed: ECONNRESET")).isTrue();
        assertThat(SessionHealth.isTransient("Agent timed out after 600s")).isTrue();
        assertThat(SessionHealth.isTransient("API Error: 429 rate limit exceeded")).isTrue();
        assertThat(SessionHealth.isTransient("prompt is too long: 230000 tokens > 200000 maximum")).isFalse();
        assertThat(SessionHealth.isTransient("No conversation found with session ID")).isFalse();

        for (int i = 0; i < 20; i++) {
            assertThat(memory.recordFailure(agent, "network error: ECONNREFUSED")).isFalse();
        }
        assertThat(sessions.find("a1")).isEmpty(); // never even counted
    }

    @Test
    void theTenthFailureInARowGivesUpTheSessionAndASuccessStartsTheCountOver() {
        for (int i = 0; i < 9; i++) {
            assertThat(memory.recordFailure(agent, "prompt is too long")).isFalse();
        }
        memory.recordSuccess(agent);
        assertThat(sessions.find("a1").orElseThrow().sessionFailures()).isZero();

        for (int i = 0; i < 9; i++) {
            memory.recordFailure(agent, "prompt is too long");
        }
        assertThat(memory.recordFailure(agent, "prompt is too long")).isTrue();
        assertThat(sessions.find("a1").orElseThrow().sessionFailures()).isZero(); // the fresh session starts clean
    }

    @Test
    void theSessionModelIsRememberedAndADifferentOneMeansANewSession() {
        assertThat(memory.lastModel("a1")).isNull(); // never recorded
        assertThat(memory.modelChanged("a1", "opus")).isFalse();

        memory.recordModel(agent, "opus");
        assertThat(memory.lastModel("a1")).isEqualTo("opus");
        assertThat(memory.modelChanged("a1", "opus")).isFalse();
        assertThat(memory.modelChanged("a1", "sonnet")).isTrue();

        memory.recordModel(agent, null); // the CLI's own default model
        assertThat(memory.lastModel("a1")).isEmpty();
    }
}
