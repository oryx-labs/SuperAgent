package com.superagent.agent.chat;

import com.superagent.agent.log.AgentLogService;
import com.superagent.agent.memory.AgentMemoryService;
import com.superagent.api.chat.StreamEventDto;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.chat.AgentEvent;
import com.superagent.core.chat.AgentEventType;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.AgentRunner;
import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.chat.SessionStatus;
import com.superagent.core.provider.ModelRouter;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.settings.SettingsService;
import com.superagent.skills.SkillService;
import com.superagent.worker.hub.WorkspacePlacement;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A member who writes while another member's turn runs waits in line, instead of being turned away. */
class TurnLineTest {

    /** A reply's stream: the events it was sent, as "type:payload". */
    static final class Recorder extends SseEmitter {
        final List<String> sent = new CopyOnWriteArrayList<>();
        volatile boolean completed;

        @Override
        public void send(SseEventBuilder builder) {
            builder.build().stream().map(d -> d.getData()).filter(StreamEventDto.class::isInstance)
                    .map(StreamEventDto.class::cast).forEach(e -> sent.add(e.type() + ":" + e.payload()));
        }

        @Override
        public void complete() {
            completed = true;
        }
    }

    private final ChatStore store = mock(ChatStore.class);
    private final AgentRunner claude = mock(AgentRunner.class);
    private final List<String> saved = new CopyOnWriteArrayList<>();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private final Map<String, CountDownLatch> holds = new ConcurrentHashMap<>();
    private final List<Recorder> streams = new CopyOnWriteArrayList<>();
    private final ChatService chat;

    TurnLineTest() throws Exception {
        Agent agent = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice", AgentKind.STANDARD,
                Instant.now(), Instant.now());
        AgentLogService runLog = mock(AgentLogService.class);
        AgentMemoryService memory = new AgentMemoryService(null, store, null, null, null, null, null, null, null, List.of(),
                10, 2, 30, 3, "Asia/Shanghai", 10, 60000, runLog) {
            @Override public boolean modelChanged(String agentId, String model) { return false; }
            @Override public String read(Agent a) { return ""; }
            @Override public String missedSince(ChatSession s, java.util.function.Function<String, String> names) { return null; }
            @Override public void recordSuccess(Agent a) { }
            @Override public void recordModel(Agent a, String model) { }
        };
        AgentStore agents = mock(AgentStore.class);
        when(agents.find("a1")).thenReturn(Optional.of(agent));
        com.superagent.core.agent.AgentMemberStore members = mock(com.superagent.core.agent.AgentMemberStore.class);
        when(members.members("a1")).thenReturn(List.of());
        SkillService skills = mock(SkillService.class);
        when(skills.forAgent(anyString(), anyString())).thenReturn(List.of());
        when(skills.index(any(), anyBoolean())).thenReturn("");
        Instant t = Instant.now().minusSeconds(60);
        ChatSession s1 = new ChatSession("s1", "Ada", AgentType.CLAUDE, "c1", "/tmp/ws-" + UUID.randomUUID(), "a1",
                SessionStatus.ACTIVE, t, t, "sonnet", ChatSession.FIRST, 0);
        when(store.listSessionsByAgent("a1")).thenReturn(List.of(s1));
        when(store.findSession("s1")).thenReturn(Optional.of(s1));
        doAnswer(i -> {
            ChatMessage m = i.getArgument(0);
            saved.add(m.role() == MessageRole.USER ? m.author() + ":" + m.content() : "reply");
            return null;
        }).when(store).appendMessage(any());
        when(claude.type()).thenReturn(AgentType.CLAUDE);
        doAnswer(i -> {
            AgentRunRequest r = i.getArgument(0);
            prompts.add(r.prompt());
            CountDownLatch hold = holds.entrySet().stream().filter(h -> r.prompt().contains(h.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
            if (hold != null) {
                hold.await(10, TimeUnit.SECONDS);
            }
            ((com.superagent.core.chat.AgentEventSink) i.getArgument(1)).emit(
                    new AgentEvent(r.sessionId(), null, 1, AgentEventType.TEXT, "ok", Instant.now()));
            return null;
        }).when(claude).runChat(any(), any(), any());
        ModelRouter router = mock(ModelRouter.class);
        when(router.cliFor("sonnet")).thenReturn(Optional.of("claude"));
        when(router.chatModels()).thenReturn(List.of("sonnet"));
        chat = new ChatService(store, agents, mock(SettingsService.class), null,
                mock(com.superagent.runtime.attachment.ImageAttachmentStore.class), mock(com.superagent.files.FileService.class),
                skills, memory, runLog, List.of(claude), mock(com.superagent.runtime.mcp.McpGrants.class), members,
                mock(com.superagent.core.user.UserStore.class), "/tmp/sa-turn-line-" + UUID.randomUUID(), "", "Read",
                false, 1000, false, "") {
            @Override
            SseEmitter newStream(long timeoutMs) {
                Recorder r = new Recorder();
                streams.add(r);
                return r;
            }
        };
        chat.setModelRouter(router);
        WorkspacePlacement placement = mock(WorkspacePlacement.class);
        when(placement.fits(anyString(), anyString(), any())).thenReturn(true);
        when(placement.usable(anyString())).thenReturn(true);
        chat.setPlacement(placement);
    }

    private static void until(java.util.function.BooleanSupplier done) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!done.getAsBoolean()) {
            assertThat(System.currentTimeMillis()).as("waited too long").isLessThan(deadline);
            Thread.sleep(10);
        }
    }

    private boolean ran(String text) {
        return prompts.stream().anyMatch(p -> p.contains(text));
    }

    private Recorder send(String user, String text) {
        return TenantContext.call("A", () -> (Recorder) chat.sendMessage("s1", text, List.of(), List.of(), user, "sonnet"));
    }

    @Test
    void aMessageSentDuringAnotherMembersTurnWaitsThenRunsWithNothingSavedBefore() throws Exception {
        CountDownLatch alicesTurn = new CountDownLatch(1);
        holds.put("一", alicesTurn);
        Recorder alice = send("alice", "一");
        until(() -> ran("一"));

        Recorder bob = send("bob", "二");
        assertThat(bob.sent).containsExactly("queued:{\"by\":\"alice\",\"ahead\":0}");
        assertThat(saved).as("not saved while it waits: the timeline keeps each question by its answer")
                .containsExactly("alice:一");
        assertThatThrownBy(() -> send("bob", "三")).isInstanceOf(ChatBusyException.class).hasMessageContaining("排队");

        alicesTurn.countDown();
        until(() -> bob.completed);
        assertThat(alice.completed).isTrue();
        assertThat(saved).containsExactly("alice:一", "reply", "bob:二", "reply");
        assertThat(bob.sent).contains("text:ok").last().asString().startsWith("done:");
    }

    @Test
    void stoppingAMessageInLineTakesItOutAndItNeverRuns() throws Exception {
        CountDownLatch alicesTurn = new CountDownLatch(1);
        holds.put("一", alicesTurn);
        send("alice", "一");
        until(() -> ran("一"));
        Recorder bob = send("bob", "二");
        Recorder carol = send("carol", "三");
        assertThat(carol.sent).containsExactly("queued:{\"by\":\"alice\",\"ahead\":1}");

        TenantContext.run("A", () -> chat.stopGeneration("s1", "bob"));
        assertThat(bob.sent).contains("unqueued:已取消排队，这条消息没有发出");
        assertThat(bob.completed).isTrue();
        assertThat(carol.sent).as("carol moves up").contains("queued:{\"by\":\"alice\",\"ahead\":0}");

        alicesTurn.countDown();
        until(() -> carol.completed);
        assertThat(saved).containsExactly("alice:一", "reply", "carol:三", "reply");
        assertThat(ran("二")).isFalse();
    }
}
