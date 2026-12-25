package com.superagent.agent.chat;

import com.superagent.agent.log.AgentLogService;
import com.superagent.agent.memory.AgentMemoryService;
import com.superagent.api.chat.StreamEventDto;
import com.superagent.cluster.ClusterNodeService;
import com.superagent.cluster.ClusterPeerClient;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.chat.AgentRunner;
import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.LiveEventRow;
import com.superagent.core.chat.LiveTurnRow;
import com.superagent.core.chat.LiveTurnStore;
import com.superagent.core.chat.SessionStatus;
import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.settings.SettingsService;
import com.superagent.skills.SkillService;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A chat turn keeps running where it started, but its live state is company-wide (docs/prd/superagent-cluster.html §7):
 * another router reads it, follows its events and passes a stop on to the router running it.
 */
class LiveCrossRouterTest {

    private static final Instant T0 = Instant.parse("2026-12-19T10:00:00Z");

    private static final class Recorder extends SseEmitter {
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

    /** The live-turn table in memory. */
    private static final class MemoryLiveTurns implements LiveTurnStore {
        final Map<String, LiveTurnRow> turns = new LinkedHashMap<>();
        final Map<String, List<LiveEventRow>> events = new LinkedHashMap<>();

        @Override
        public void start(LiveTurnRow row) {
            turns.put(row.sessionId(), row);
            events.put(row.sessionId(), new ArrayList<>());
        }

        @Override
        public void append(String sessionId, List<LiveEventRow> events, String text, String activity, Instant now) {
            this.events.computeIfAbsent(sessionId, k -> new ArrayList<>()).addAll(events);
            LiveTurnRow r = turns.get(sessionId);
            if (r != null) {
                turns.put(sessionId, new LiveTurnRow(r.sessionId(), r.agentId(), r.ownerNode(), r.userId(), r.byName(),
                        r.state(), text == null ? r.text() : text, activity == null ? r.activity() : activity,
                        r.startedAt(), now));
            }
        }

        @Override
        public void finish(String sessionId, String state, Instant now) {
            LiveTurnRow r = turns.get(sessionId);
            if (r != null) {
                turns.put(sessionId, new LiveTurnRow(r.sessionId(), r.agentId(), r.ownerNode(), r.userId(), r.byName(),
                        state, r.text(), r.activity(), r.startedAt(), now));
            }
        }

        @Override
        public Optional<LiveTurnRow> find(String sessionId) {
            return Optional.ofNullable(turns.get(sessionId));
        }

        private boolean fresh(LiveTurnRow r, Instant now) {
            return r != null && r.state().equals(LiveTurnRow.RUNNING) && r.updatedAt().isAfter(now.minus(STALE));
        }

        @Override
        public Optional<LiveTurnRow> runningBySession(String sessionId, Instant now) {
            LiveTurnRow r = turns.get(sessionId);
            return fresh(r, now) ? Optional.of(r) : Optional.empty();
        }

        @Override
        public Optional<LiveTurnRow> runningByAgent(String agentId, Instant now) {
            return turns.values().stream().filter(r -> r.agentId().equals(agentId) && fresh(r, now))
                    .max(Comparator.comparing(LiveTurnRow::startedAt));
        }

        @Override
        public List<LiveTurnRow> running(Instant now) {
            return turns.values().stream().filter(r -> fresh(r, now)).toList();
        }

        @Override
        public List<LiveEventRow> eventsAfter(String sessionId, long afterSeq) {
            return events.getOrDefault(sessionId, List.of()).stream().filter(e -> e.seq() > afterSeq).toList();
        }

        @Override
        public void cleanup(Instant before) {
        }
    }

    private static final class Nodes implements ClusterNodeStore {
        final Map<String, ClusterNode> rows = new LinkedHashMap<>();

        @Override public void save(ClusterNode node) { rows.put(node.nodeId(), node); }

        @Override public void heartbeat(String nodeId, Instant at) { }

        @Override public void delete(String nodeId) { rows.remove(nodeId); }
        @Override public Optional<ClusterNode> find(String nodeId) { return Optional.ofNullable(rows.get(nodeId)); }
        @Override public List<ClusterNode> list() { return new ArrayList<>(rows.values()); }
    }

    private final ChatStore store = mock(ChatStore.class);
    private final AgentStore agents = mock(AgentStore.class);
    private final com.superagent.core.agent.AgentMemberStore members = mock(com.superagent.core.agent.AgentMemberStore.class);
    private final MemoryLiveTurns liveTurns = new MemoryLiveTurns();
    private final ClusterPeerClient peer = mock(ClusterPeerClient.class);
    private final Agent agent = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, T0, T0);
    private final List<AgentRunner> noRunners = List.of();
    private final AgentMemoryService memory;
    private final AgentLogService runLog = mock(AgentLogService.class);
    private final SkillService skills = mock(SkillService.class);
    private final ChatService chat;

    LiveCrossRouterTest() {
        memory = new AgentMemoryService(null, store, null, null, null, null, null, null, null, List.of(),
                10, 2, 30, 3, "Asia/Shanghai", 10, 60000, runLog) {
            @Override public boolean modelChanged(String agentId, String model) { return false; }
            @Override public String read(Agent a) { return ""; }
        };
        when(agents.find("a1")).thenReturn(Optional.of(agent));
        when(members.members("a1")).thenReturn(List.of());
        when(skills.forAgent(anyString(), anyString())).thenReturn(List.of());
        when(skills.index(org.mockito.ArgumentMatchers.any(), anyBoolean())).thenReturn("");
        ChatSession s1 = new ChatSession("s1", "Ada", AgentType.CLAUDE, null, "/tmp/sa-live-s1", "a1",
                SessionStatus.ACTIVE, T0, T0);
        when(store.findSession("s1")).thenReturn(Optional.of(s1));
        when(store.listSessionsByAgent("a1")).thenReturn(List.of(s1));
        chat = build(null);
    }

    /** This router's ChatService; with a recorder, its live viewers' streams are recorded instead of opened. */
    private ChatService build(Recorder recorder) {
        ChatService service = new ChatService(store, agents, mock(SettingsService.class), null, null, null, skills,
                memory, runLog, noRunners, mock(com.superagent.runtime.mcp.McpGrants.class), members, null, "/tmp/sa-live",
                "", "Read", false, 1000, false, "") {
            @Override
            SseEmitter newWatcher() {
                return recorder != null ? recorder : super.newWatcher();
            }
        };
        service.setLiveStore(liveTurns);
        service.setClusterNode(new ClusterNodeService(new Nodes(), "node-a", "router+worker", null, null, 5000, 15000));
        service.setClusterPeer(peer);
        return service;
    }

    @Test
    void aTurnRunningOnAnotherRouterIsReadFollowedAndStopped() {
        liveTurns.start(new LiveTurnRow("s1", "a1", "node-b", "alice", "Alice", LiveTurnRow.RUNNING, "", null, T0,
                Instant.now()));
        liveTurns.append("s1", List.of(new LiveEventRow(1, "text", "你")), "你", "Read", Instant.now());
        when(peer.post(anyString(), anyString(), anyString(), anyString())).thenReturn(true);

        TenantContext.run("A", () -> {
            var dto = chat.live("s1");
            assertThat(dto.running()).isTrue();
            assertThat(dto.by()).isEqualTo("alice");
            assertThat(dto.byName()).isEqualTo("Alice");
            assertThat(dto.text()).isEqualTo("你");
            assertThat(dto.activity()).isEqualTo("Read");
            assertThat(dto.sessionId()).isEqualTo("s1");

            assertThat(chat.replyingAgents("alice")).containsExactly("a1");
            assertThat(chat.replyingAgents("carol")).isEmpty();

            chat.stopGeneration("s1", "carol");
        });
        verify(peer).post("node-b", "/api/v1/sessions/s1/stop", "carol", "A");

        Recorder viewer = new Recorder();
        ChatService watching = build(viewer);
        watching.start();
        try {
            TenantContext.run("A", () -> watching.watchLive("s1", "bob"));
            await(() -> viewer.sent.size() == 1);
            assertThat(viewer.sent).containsExactly("text:你");

            liveTurns.append("s1", List.of(new LiveEventRow(2, "done", "你好")), "你好", null, Instant.now());
            liveTurns.finish("s1", LiveTurnRow.DONE, Instant.now());
            await(() -> viewer.completed);
            assertThat(viewer.sent).containsExactly("text:你", "done:你好");
        } finally {
            watching.stop();
        }
    }

    @Test
    void aLocalTurnIsWrittenForOtherRoutersAsItGoes() {
        ChatService.LiveTurn turn = new ChatService.LiveTurn("alice", "Alice", T0);
        turn.attach("s1", "a1", "node-a", "A", liveTurns);
        turn.publish(new StreamEventDto("text", 1, "你"));
        turn.publish(new StreamEventDto("tool_use", 2, "Read"));
        turn.publish(new StreamEventDto("text", 3, "好"));
        turn.flush(liveTurns);

        assertThat(liveTurns.find("s1")).get().satisfies(r -> {
            assertThat(r.ownerNode()).isEqualTo("node-a");
            assertThat(r.text()).isEqualTo("你好");
            assertThat(r.activity()).isEqualTo("Read");
            assertThat(r.running()).isTrue();
        });
        assertThat(liveTurns.eventsAfter("s1", 0)).extracting(LiveEventRow::type, LiveEventRow::payload)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("text", "你"),
                        org.assertj.core.groups.Tuple.tuple("tool_use", "Read"),
                        org.assertj.core.groups.Tuple.tuple("text", "好"));

        turn.publish(new StreamEventDto("text", 4, "！"));
        turn.finish(liveTurns, LiveTurnRow.DONE);
        assertThat(liveTurns.find("s1")).get().satisfies(r -> {
            assertThat(r.running()).isFalse();
            assertThat(r.text()).isEqualTo("你好！");
        });
        assertThat(liveTurns.eventsAfter("s1", 0)).hasSize(4);
        turn.flush(liveTurns); // nothing more is written after it ended
        assertThat(liveTurns.eventsAfter("s1", 0)).hasSize(4);
    }

    private static void await(java.util.function.BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + 3000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
