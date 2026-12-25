package com.superagent.agent.memory;

import com.superagent.agent.log.AgentLogService;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentSessionState;
import com.superagent.core.agent.AgentSessionStateStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.memory.MemoryDigest;
import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Facts one line each: a person's are pinned, distilling adds, rewrites and drops the rest, the summary follows. */
class AgentMemoryWriteTest {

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
    private final InMemoryMemory store = new InMemoryMemory();
    private String modelAnswer;
    private String lastPrompt;

    private final AgentMemoryService memory = new AgentMemoryService(null, null, sessions, store, store, store, store, null,
            null, List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class)) {
        @Override
        String summarize(Agent agent, String prompt) {
            lastPrompt = prompt;
            return modelAnswer;
        }
    };
    private final Agent agent = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, Instant.now(), Instant.now());

    private void distill(String answer) {
        modelAnswer = answer;
        memory.consolidate(agent, List.of(new ChatMessage("m1", "s1", MessageRole.USER, "随便聊聊", Instant.now())));
    }

    @Test
    void factsAreAddedByACategoryAndTheSummaryFollowsThem() {
        memory.addByPerson(agent, "alice", "用户偏好", "  回答用中文  ");
        memory.addByAgent(agent, "alice", "关于用户", "在杭州", "chat:s1");
        memory.addByPerson(agent, "alice", "踩过的坑", "18080 不能随便重启");

        assertThat(memory.facts(agent)).extracting(MemoryFact::category)
                .containsExactlyInAnyOrder("用户偏好", "用户偏好", "踩过的坑"); // 关于用户 is the old name of 用户偏好
        assertThat(memory.read(agent)).startsWith("# Ada 的记忆").contains("## 踩过的坑\n- 18080 不能随便重启")
                .containsSubsequence("## 用户偏好", "- 在杭州", "- 回答用中文");
        assertThat(memory.facts(agent)).filteredOn(f -> f.text().equals("回答用中文"))
                .allSatisfy(f -> assertThat(f.pinned()).isTrue());
        assertThat(store.events).extracting(MemoryEvent::action).containsOnly(MemoryEvent.Action.ADD);

        assertThatThrownBy(() -> memory.addByPerson(agent, "alice", "  ", " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> memory.addByPerson(agent, "alice", "x".repeat(40), "y"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> memory.addByPerson(agent, "alice", "项目", "y".repeat(501)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void distillingAddsRewritesAndDropsFactsButNeverTouchesAPersons() {
        MemoryFact pinned = memory.addByPerson(agent, "alice", "工作约定", "提交信息用英文");
        MemoryFact old = memory.addByAgent(agent, "alice", "项目理解", "看板项目给 A 客户", "chat:s0");

        distill("""
                ADD|用户偏好|回答简短
                UPDATE|%s|项目理解|看板项目给 B 客户
                DELETE|%s
                """.formatted(old.id(), pinned.id())); // a delete of a person's fact is ignored

        assertThat(memory.facts(agent)).extracting(MemoryFact::text)
                .containsExactlyInAnyOrder("回答简短", "看板项目给 B 客户", "提交信息用英文");
        assertThat(memory.read(agent)).contains("## 用户偏好\n- 回答简短").contains("## 项目理解\n- 看板项目给 B 客户");
        assertThat(store.events).extracting(MemoryEvent::action)
                .contains(MemoryEvent.Action.ADD, MemoryEvent.Action.UPDATE);
        assertThat(store.events).noneMatch(e -> e.action() == MemoryEvent.Action.DELETE);
        // Where it came from is kept, and the cursor advances so the same messages aren't distilled again.
        assertThat(memory.facts(agent)).filteredOn(f -> f.text().equals("回答简短"))
                .allSatisfy(f -> assertThat(f.sourceRef()).isEqualTo("chat:s1"));
        assertThat(sessions.find("a1")).get().extracting(AgentSessionState::summarizedUntil).isNotNull();
    }

    @Test
    void noneAndAnOffProtocolAnswerChangeNothingAndKeepTheCursor() {
        memory.addByPerson(agent, "alice", "用户偏好", "回答简短");
        distill("NONE");
        assertThat(memory.facts(agent)).hasSize(1);
        assertThat(sessions.find("a1")).get().extracting(AgentSessionState::summarizedUntil).isNotNull(); // read it all

        sessions.softDelete("a1", "system", "test", Instant.now());
        distill("抱歉，我无法完成这个请求。");
        assertThat(memory.facts(agent)).hasSize(1);
        assertThat(sessions.find("a1")).isEmpty(); // retried later
        assertThat(lastPrompt).contains("回答简短"); // what is there goes to the model
    }

    @Test
    void everyFactReachesTheKnowledgeIndexAndItsCopyGoesOnDelete() {
        KnowledgeIndex index = mock(KnowledgeIndex.class);
        memory.setKnowledgeIndex(index);

        MemoryFact fact = memory.addByPerson(agent, "alice", "项目理解", "看板项目给 A 客户");
        verify(index).changedPieces(eq("memory_fact"), eq(fact.id()), eq("Ada 的记忆"),
                eq(List.of(new KnowledgeIndex.Piece("项目理解", "看板项目给 A 客户"))), eq("alice"), eq("a1"),
                isNull(), any());

        memory.deleteByPerson(agent, "alice", fact.id());
        verify(index).removed("memory_fact", fact.id());
        assertThat(memory.read(agent)).isNull(); // the last fact went with it
        // The summary row stays with its delete mark; only the default view is empty.
        assertThat(store.find(MemoryScope.AGENT, "a1")).isEmpty();
        assertThat(store.summaryMarks).containsKey("AGENT:a1");
        // The row stays with its delete mark; only the default view is empty.
        assertThat(store.facts.get(fact.id())).satisfies(f -> {
            assertThat(f.status()).isEqualTo(MemoryFact.Status.DELETED);
            assertThat(f.deletedAt()).isNotNull();
            assertThat(f.deletedBy()).isEqualTo("alice");
            assertThat(f.deleteReason()).contains("user deleted");
        });
        assertThat(store.events).extracting(MemoryEvent::action).contains(MemoryEvent.Action.DELETE);

        MemoryFact later = memory.addByAgent(agent, "alice", "踩过的坑", "x", null);
        store.save(new MemoryDigest("dig-1", MemoryScope.AGENT, "a1", Instant.now(), Instant.now(), "m1", "m2", 1,
                "- 摘要", MemoryDigest.Status.PRODUCED, Instant.now()));
        sessions.save(new AgentSessionState("a1", Instant.now(), "model-x", 0, Instant.now()));
        memory.forget(agent, "bob");
        org.mockito.Mockito.verify(index, org.mockito.Mockito.atLeastOnce()).removed(eq("memory_fact"), anyString());
        assertThat(memory.facts(agent)).isEmpty();
        assertThat(store.facts).containsKeys(fact.id(), later.id());
        assertThat(store.facts.get(later.id())).satisfies(f -> {
            assertThat(f.deletedAt()).isNotNull();
            assertThat(f.deletedBy()).isEqualTo("bob");
            assertThat(f.deleteReason()).contains("agent deleted");
        });
        assertThat(sessions.find("a1")).isEmpty();
        assertThat(sessions.deletedAt).containsKey("a1");
        assertThat(store.find(MemoryScope.AGENT, "a1")).isEmpty(); // nothing left to read, the summary row stays marked
        assertThat(store.summaryMarks).containsKey("AGENT:a1");
        assertThat(store.summaryMarks.get("AGENT:a1")).satisfies(m -> {
            assertThat(m.by()).isEqualTo("bob");
            assertThat(m.reason()).contains("agent deleted");
        });
        assertThat(memory.digests(agent)).isEmpty();
        assertThat(store.digests).containsKey("dig-1");
        assertThat(store.digestMarks.get("dig-1")).satisfies(m -> {
            assertThat(m.by()).isEqualTo("bob");
            assertThat(m.reason()).contains("agent deleted");
            assertThat(m.at()).isNotNull();
        });
    }

    @Test
    void distillingSkipsWhenNoModelCanRunAndKeepsTheCursor() {
        var providers = mock(com.superagent.platform.provider.ProviderService.class);
        var settings = mock(com.superagent.platform.settings.SettingsService.class);
        var router = mock(com.superagent.core.provider.ModelRouter.class);
        var log = mock(AgentLogService.class);
        org.mockito.Mockito.when(router.cheapest()).thenReturn(Optional.empty());
        org.mockito.Mockito.when(router.chatModels()).thenReturn(List.of());
        org.mockito.Mockito.when(settings.agentDefaultModel()).thenReturn("unavailable");
        var service = new AgentMemoryService(null, null, sessions, store, store, store, store, providers, settings, List.of(),
                10, 2, 30, 3, "Asia/Shanghai", 10, 10, log);
        service.setModelRouter(router);
        try {
            service.consolidate(agent, List.of(new ChatMessage("m", "s", MessageRole.USER, "message", Instant.now())));
            assertThat(sessions.find("a1")).isEmpty();
            org.mockito.Mockito.verify(log).warn(org.mockito.ArgumentMatchers.eq(agent),
                    org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("本次记忆整理已跳过"),
                    org.mockito.ArgumentMatchers.contains("没有可用的模型及凭证"));
            assertThat(store.facts).isEmpty(); // nothing written either
        } finally {
            service.shutdown();
        }
    }

    @Test
    void aCompanyWithNoModelDistilsOnTheOwnersComputer(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var providers = mock(com.superagent.platform.provider.ProviderService.class);
        var settings = mock(com.superagent.platform.settings.SettingsService.class);
        var router = mock(com.superagent.core.provider.ModelRouter.class);
        org.mockito.Mockito.when(router.cheapest()).thenReturn(Optional.empty());
        org.mockito.Mockito.when(router.chatModels()).thenReturn(List.of());
        var machines = mock(com.superagent.core.worker.CliMachines.class);
        org.mockito.Mockito.when(machines.ownScratchFor("alice")).thenReturn(Optional.of(
                new com.superagent.core.worker.CliMachines.Scratchspace(dir.toString(), "alice", List.of("codex"))));
        var captured = new java.util.concurrent.atomic.AtomicReference<com.superagent.core.chat.AgentRunRequest>();
        com.superagent.core.chat.AgentRunner runner = new com.superagent.core.chat.AgentRunner() {
            public com.superagent.core.chat.AgentType type() { return com.superagent.core.chat.AgentType.CODEX; }
            public boolean runsOnOwnSignIn() { return true; }
            public void run(com.superagent.core.chat.AgentRunRequest request, com.superagent.core.chat.AgentEventSink sink,
                            com.superagent.core.chat.Cancellation cancellation) {
                captured.set(request);
                sink.emit(new com.superagent.core.chat.AgentEvent(request.sessionId(), null, 0,
                        com.superagent.core.chat.AgentEventType.RESULT,
                        "{\"ops\":[{\"op\":\"add\",\"category\":\"fact\",\"text\":\"部署在周五\"}]}", Instant.now()));
            }
        };
        var service = new AgentMemoryService(null, null, sessions, store, store, store, store, providers, settings,
                List.of(runner), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        service.setModelRouter(router);
        service.setMachines(machines);
        try {
            // Their CLI's own sign-in and its default model: nothing of the company's goes along.
            assertThat(service.summarize(agent, "distill")).contains("部署在周五");
            assertThat(captured.get().credential()).isNull();
            assertThat(captured.get().model()).isNull();
            assertThat(captured.get().textOnly()).isTrue();
            org.mockito.Mockito.verify(machines).ownScratchFor("alice"); // the agent's owner pays, nobody else is asked
        } finally {
            service.shutdown();
        }
    }

    @Test
    void summarizerUsesTextOnlyProfileWithLocalLoginAndKeepsItsResult() {
        var providers = mock(com.superagent.platform.provider.ProviderService.class);
        var settings = mock(com.superagent.platform.settings.SettingsService.class);
        org.mockito.Mockito.when(settings.agentDefaultModel()).thenReturn("memory-model");
        org.mockito.Mockito.when(providers.cliFor("memory-model")).thenReturn(java.util.Optional.of("codex"));
        var captured = new java.util.concurrent.atomic.AtomicReference<com.superagent.core.chat.AgentRunRequest>();
        com.superagent.core.chat.AgentRunner runner = new com.superagent.core.chat.AgentRunner() {
            public com.superagent.core.chat.AgentType type() { return com.superagent.core.chat.AgentType.CODEX; }
            public void run(com.superagent.core.chat.AgentRunRequest request, com.superagent.core.chat.AgentEventSink sink,
                            com.superagent.core.chat.Cancellation cancellation) {
                captured.set(request);
                sink.emit(new com.superagent.core.chat.AgentEvent(request.sessionId(), null, 0,
                        com.superagent.core.chat.AgentEventType.RESULT, "NONE", Instant.now()));
            }
        };
        var service = new AgentMemoryService(null, null, sessions, store, store, store, store, providers, settings,
                List.of(runner), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        try {
            assertThat(service.summarize(agent, "distill this conversation")).isEqualTo("NONE");
            assertThat(captured.get().textOnly()).isTrue();
            assertThat(captured.get().credential()).isNull(); // preserve Codex login fallback
            assertThat(captured.get().mcpConfig()).isNull();
            assertThat(captured.get().allowedTools()).isEmpty();
        } finally {
            service.shutdown();
        }
    }

    @Test
    void reindexingRebuildsEveryAgentsFactCopies() {
        com.superagent.core.agent.AgentStore agents = mock(com.superagent.core.agent.AgentStore.class);
        org.mockito.Mockito.when(agents.list()).thenReturn(List.of(agent));
        var service = new AgentMemoryService(agents, null, sessions, store, store, store, store, null, null, List.of(),
                10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        KnowledgeIndex index = mock(KnowledgeIndex.class);
        service.setKnowledgeIndex(index);
        service.addByPerson(agent, "alice", "用户偏好", "回答简短");
        MemoryFact gone = service.addByPerson(agent, "alice", "项目理解", "已经删掉的事实");
        service.deleteByPerson(agent, "alice", gone.id());
        org.mockito.Mockito.clearInvocations(index);

        assertThat(service.reindexAll()).isEqualTo(1);
        verify(index).changedPieces(eq("memory_fact"), anyString(), eq("Ada 的记忆"),
                eq(List.of(new KnowledgeIndex.Piece("用户偏好", "回答简短"))), eq("alice"), eq("a1"), isNull(), any());
        org.mockito.Mockito.verify(index, org.mockito.Mockito.never()).changedPieces(eq("memory_fact"), eq(gone.id()),
                anyString(), any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aFinishedTaskPromotesWhatWillStillMatterAndLeavesTheRest() {
        com.superagent.core.agent.AgentStore agents = mock(com.superagent.core.agent.AgentStore.class);
        org.mockito.Mockito.when(agents.find("a1")).thenReturn(Optional.of(agent));
        com.superagent.core.task.TaskAgentStore taskAgents = mock(com.superagent.core.task.TaskAgentStore.class);
        org.mockito.Mockito.when(taskAgents.agentOf("t1")).thenReturn(Optional.of("a1"));
        var service = new AgentMemoryService(agents, null, sessions, store, store, store, store, null, null, List.of(),
                10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        service.setTaskAgents(taskAgents);

        service.addTaskFact(agent, "t1", "alice", "项目理解", "接口统一返回 ApiResponse", "task:t1");
        service.addTaskFact(agent, "t1", "alice", "进行中与待办", "等前端联调", "task:t1");
        service.taskFinished("t1");

        assertThat(service.facts(agent)).extracting(MemoryFact::text).containsExactly("接口统一返回 ApiResponse");
        assertThat(service.taskFacts("t1")).extracting(MemoryFact::category, MemoryFact::status)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("项目理解", MemoryFact.Status.SUPERSEDED),
                        org.assertj.core.groups.Tuple.tuple("进行中与待办", MemoryFact.Status.ACTIVE));
        assertThat(store.events).extracting(MemoryEvent::action).contains(MemoryEvent.Action.ADD,
                MemoryEvent.Action.PROMOTE);

        // Ran once more or a second finish: the same text isn't promoted twice.
        service.addTaskFact(agent, "t1", "alice", "项目理解", "接口统一返回 ApiResponse", "task:t1");
        service.taskFinished("t1");
        assertThat(service.facts(agent)).hasSize(1);
    }

    @Test
    void aFactWhoseSourceTheReaderCannotSeeIsLeftOut() {
        MemoryFact visible = memory.addByPerson(agent, "alice", "项目理解", "接口统一返回 ApiResponse");
        MemoryFact hidden = memory.addByAgent(agent, "alice", "项目理解", "只在某个人任务里成立的事", "task:t2");
        // bob may see t1 but not t2 (say, someone else's task); alice may see both:
        memory.setSourceAccess((ref, reader) -> !("task:t2".equals(ref) && "bob".equals(reader)));

        assertThat(memory.facts(agent)).hasSize(2); // distilling and the summary still see everything
        assertThat(memory.facts(agent, "bob")).extracting(MemoryFact::id).containsExactly(visible.id());
        assertThat(memory.search(agent, "bob", "任务", 8)).isEmpty();
        assertThat(memory.search(agent, "bob", "接口", 8)).extracting(KnowledgeHit::ref)
                .allMatch(ref -> ref.startsWith("memory_fact:" + visible.id() + "#"));
        assertThat(memory.facts(agent, "alice")).hasSize(2); // someone who may see the task keeps it
        assertThat(store.facts).containsKey(hidden.id());
    }
}
