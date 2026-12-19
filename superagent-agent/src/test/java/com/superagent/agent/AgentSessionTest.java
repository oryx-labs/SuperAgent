package com.superagent.agent;

import com.superagent.agent.chat.ChatService;
import com.superagent.api.agent.AgentDto;
import com.superagent.api.agent.CreateAgentRequest;
import com.superagent.api.chat.CreateSessionRequest;
import com.superagent.api.chat.SessionDto;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentMemberStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.error.BusyException;
import com.superagent.platform.user.PeopleDirectory;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Every agent needs its owning session: one made while no Worker was online (the workspace couldn't be placed) must
 * not be left behind without one, and one that already was gets its session when listed.
 */
class AgentSessionTest {

    private static final Instant T0 = Instant.parse("2026-12-19T08:12:27Z");

    private final Map<String, Agent> rows = new LinkedHashMap<>();
    private final Map<String, String> sessions = new HashMap<>(); // agentId → sessionId
    private final ChatService chats = mock(ChatService.class);
    private final AgentMemberStore members = mock(AgentMemberStore.class);
    private final PeopleDirectory people = mock(PeopleDirectory.class);
    private final AgentService agents = service();

    AgentSessionTest() {
        when(members.members(any())).thenReturn(List.of());
        when(members.agentsOf(any())).thenReturn(List.of());
        when(people.find(any())).thenReturn(Optional.empty());
        when(chats.currentSessionId(anyString())).thenAnswer(inv -> sessions.get(inv.<String>getArgument(0)));
        when(chats.createSession(any())).thenAnswer(inv -> {
            CreateSessionRequest r = inv.getArgument(0);
            String id = "s-" + r.agentId();
            sessions.put(r.agentId(), id);
            return new SessionDto(id, r.title(), "claude", "active", r.agentId(), T0, T0);
        });
    }

    @Test
    void aSuperAgentLeftWithoutASessionGetsOneWhenListed() {
        rows.put("sa", new Agent("sa", "SuperAgent", "🦸", null, null, null, AgentStatus.ACTIVE, "alice",
                AgentKind.SUPER, T0, T0));

        List<AgentDto> listed = agents.list("alice");

        assertThat(listed).singleElement().satisfies(a -> assertThat(a.sessionId()).isEqualTo("s-sa"));
        verify(chats, times(1)).createSession(argThat((CreateSessionRequest r) -> "sa".equals(r.agentId())));
        // listing again uses the session now there: nothing new is made
        assertThat(agents.list("alice")).singleElement().satisfies(a -> assertThat(a.sessionId()).isEqualTo("s-sa"));
        verify(chats, times(1)).createSession(any());
    }

    @Test
    void anAgentWithASessionIsLeftAsItIs() {
        rows.put("sa", new Agent("sa", "SuperAgent", "🦸", null, null, null, AgentStatus.ACTIVE, "alice",
                AgentKind.SUPER, T0, T0));
        sessions.put("sa", "s-existing");

        assertThat(agents.list("alice")).singleElement().satisfies(a -> assertThat(a.sessionId()).isEqualTo("s-existing"));
        verify(chats, times(0)).createSession(any());
    }

    @Test
    void anAgentIsTakenBackWhenItsSessionCannotBeMade() {
        AtomicBoolean noWorker = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (noWorker.get()) {
                throw new BusyException("没有在线的执行机器能跑");
            }
            CreateSessionRequest r = inv.getArgument(0);
            sessions.put(r.agentId(), "s-new");
            return new SessionDto("s-new", r.title(), "claude", "active", r.agentId(), T0, T0);
        }).when(chats).createSession(any());

        assertThatThrownBy(() -> agents.create(new CreateAgentRequest("Analyst", null, null, null, null, null), "alice"))
                .isInstanceOf(BusyException.class);

        assertThat(rows.values()).as("no agent without a session is left behind")
                .allMatch(a -> a.status() == AgentStatus.DELETED);
        assertThat(agents.owned("alice")).isEmpty();
    }

    @Test
    void theNextAttemptAfterAFailedOneSucceeds() {
        AtomicBoolean noWorker = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (noWorker.get()) {
                throw new BusyException("没有在线的执行机器能跑");
            }
            CreateSessionRequest r = inv.getArgument(0);
            String id = "s-" + r.agentId();
            sessions.put(r.agentId(), id);
            return new SessionDto(id, r.title(), "claude", "active", r.agentId(), T0, T0);
        }).when(chats).createSession(any());

        // First page load: no Worker to place a workspace on, so no SuperAgent is kept.
        assertThatThrownBy(() -> agents.list("alice")).isInstanceOf(BusyException.class);
        assertThat(rows.values()).noneMatch(a -> a.status() != AgentStatus.DELETED);

        // Once a Worker is there, the SuperAgent is made with its session.
        noWorker.set(false);
        List<AgentDto> listed = agents.list("alice");
        assertThat(listed).singleElement().satisfies(a -> {
            assertThat(a.kind()).isEqualTo("super");
            assertThat(a.sessionId()).isNotBlank();
        });
    }

    @Test
    void aSessionThatCannotBeMadeYetLeavesTheAgentListedAndIsRetried() {
        rows.put("sa", new Agent("sa", "SuperAgent", "🦸", null, null, null, AgentStatus.ACTIVE, "alice",
                AgentKind.SUPER, T0, T0));
        AtomicBoolean noWorker = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (noWorker.get()) {
                throw new BusyException("没有在线的执行机器能跑");
            }
            CreateSessionRequest r = inv.getArgument(0);
            String id = "s-" + r.agentId();
            sessions.put(r.agentId(), id);
            return new SessionDto(id, r.title(), "claude", "active", r.agentId(), T0, T0);
        }).when(chats).createSession(any());

        assertThat(agents.list("alice")).singleElement().satisfies(a -> assertThat(a.sessionId()).isNull());

        noWorker.set(false);
        assertThat(agents.list("alice")).singleElement().satisfies(a -> assertThat(a.sessionId()).isEqualTo("s-sa"));
    }

    private AgentService service() {
        AgentStore store = new AgentStore() {
            @Override public Agent create(Agent a) { rows.put(a.id(), a); return a; }
            @Override public Optional<Agent> find(String id) { return Optional.ofNullable(rows.get(id)); }
            @Override public List<Agent> list() { return List.copyOf(rows.values()); }
            @Override public void update(Agent a) { rows.put(a.id(), a); }
        };
        return new AgentService(store, chats, mock(com.superagent.skills.SkillService.class), null, members, null, null,
                people);
    }
}
