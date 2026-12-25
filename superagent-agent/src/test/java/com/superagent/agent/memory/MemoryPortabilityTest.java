package com.superagent.agent.memory;

import com.superagent.agent.AgentNotFoundException;
import com.superagent.agent.AgentService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.api.memory.MemoryExportDto;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentMemberStore;
import com.superagent.core.agent.AgentSessionState;
import com.superagent.core.agent.AgentSessionStateStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.memory.MemoryDigest;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryPortability;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.user.PeopleDirectory;
import com.superagent.skills.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import static org.mockito.Mockito.when;

/** Export/import of an agent's memory: versioned file, merge dedupe, replace, and a bad file writing nothing. */
class MemoryPortabilityTest {

    private static final Instant T1 = Instant.parse("2026-11-01T01:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-01T02:00:00Z");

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
    private final ChatStore chats = mock(ChatStore.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final KnowledgeIndex index = mock(KnowledgeIndex.class);
    private String modelAnswer = "NONE";

    private final AgentMemoryService memory = new AgentMemoryService(null, chats, sessions, store, store, store, store,
            null, null, List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class)) {
        @Override
        String summarize(Agent agent, String prompt) {
            return modelAnswer;
        }
    };
    private final Agent ada = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, T1, T1);
    private final Agent bob = new Agent("a2", "Bob", null, null, null, null, AgentStatus.ACTIVE, "bob",
            AgentKind.STANDARD, T1, T1);

    @BeforeEach
    void wire() {
        memory.setTasks(tasks);
        memory.setKnowledgeIndex(index);
        when(chats.findSession("s1")).thenReturn(Optional.of(mock(ChatSession.class)));
        when(chats.findSession("missing")).thenReturn(Optional.empty());
        when(tasks.findTask(anyString())).thenReturn(Optional.empty());
    }

    @Test
    void exportCarriesVersionSourceDigestsFactsAndSummaryButNoMessages() {
        memory.addByPerson(ada, "alice", "用户偏好", "回答用中文");
        memory.addByAgent(ada, "alice", "关于用户", "在杭州", "chat:s1");
        store.save(new MemoryDigest("d1", MemoryScope.AGENT, "a1", T1, T2, "m1", "m2", 2, "- 聊了杭州",
                MemoryDigest.Status.PRODUCED, T1));

        MemoryPortability.File file = TenantContext.call("acme", () -> memory.exportMemory(ada));

        assertThat(file.version()).isEqualTo(MemoryPortability.VERSION);
        assertThat(file.source()).isEqualTo(new MemoryPortability.Source("acme", "AGENT", "a1", "Ada"));
        assertThat(file.digests()).singleElement().satisfies(d -> {
            assertThat(d.id()).isEqualTo("d1");
            assertThat(d.fromMessageId()).isEqualTo("m1");
            assertThat(d.toMessageId()).isEqualTo("m2");
            assertThat(d.messageCount()).isEqualTo(2);
            assertThat(d.digestText()).isEqualTo("- 聊了杭州");
            assertThat(d.status()).isEqualTo("PRODUCED");
        });
        assertThat(file.facts()).extracting(MemoryPortability.Fact::text)
                .containsExactlyInAnyOrder("回答用中文", "在杭州");
        assertThat(file.facts()).filteredOn(MemoryPortability.Fact::pinned).singleElement()
                .satisfies(f -> {
                    assertThat(f.text()).isEqualTo("回答用中文");
                    assertThat(f.createdBy()).isEqualTo("alice");
                });
        assertThat(file.summary()).startsWith("# Ada 的记忆").contains("回答用中文").contains("在杭州");
        assertThat(file.events()).isEmpty();
    }

    @Test
    void mergeDedupesByContentKeepsPersonWrittenFactsAndReportsMissingRefs() {
        memory.addByPerson(bob, "bob", "用户偏好", "回答用中文");
        memory.addByAgent(bob, "bob", "踩过的坑", "端口不能随便重启", "chat:s1");

        MemoryPortability.File file = file(
                List.of(digest("old-d", "- 聊了杭州")),
                List.of(
                        fact("f1", "用户偏好", "回答用中文", null, false, "model"),
                        fact("f2", "踩过的坑", "端口不能随便重启", null, true, "alice"),
                        fact("f3", "关于用户", "在杭州", "chat:s1", false, "model"),
                        fact("f4", "项目理解", "项目用 Java", "task:t9", false, "model"),
                        fact("f5", "项目理解", "文件里的引用", "chat:missing", false, "model"),
                        fact("f6", "用户偏好", "回答用中文", null, true, "alice")));

        MemoryPortability.Import result = memory.importMemory(bob, "bob", "merge", file);

        assertThat(result.added()).isEqualTo(3);
        assertThat(result.updated()).isEqualTo(1);
        assertThat(result.skipped()).isEqualTo(2);
        assertThat(result.unresolvedRefs()).containsExactly("task:t9", "chat:missing");

        List<MemoryFact> after = memory.facts(bob);
        assertThat(after).extracting(MemoryFact::text).containsExactlyInAnyOrder(
                "回答用中文", "端口不能随便重启", "在杭州", "项目用 Java", "文件里的引用");
        // Existing person-written fact wins over the model-written copy.
        MemoryFact kept = after.stream().filter(f -> f.text().equals("回答用中文")).findFirst().orElseThrow();
        assertThat(kept.createdBy()).isEqualTo("bob");
        assertThat(kept.pinned()).isTrue();
        // Incoming person-written fact upgrades the existing model-written one, keeping its id.
        MemoryFact upgraded = after.stream().filter(f -> f.text().equals("端口不能随便重启")).findFirst().orElseThrow();
        assertThat(upgraded.pinned()).isTrue();
        assertThat(upgraded.createdBy()).isEqualTo("alice");
        // Original source refs are kept even when they don't resolve in the target company.
        assertThat(after).filteredOn(f -> f.text().equals("项目用 Java"))
                .singleElement().extracting(MemoryFact::sourceRef).isEqualTo("task:t9");
        assertThat(after).filteredOn(f -> f.text().equals("文件里的引用"))
                .singleElement().extracting(MemoryFact::sourceRef).isEqualTo("chat:missing");

        // Summary is rebuilt from the imported facts and the imported fact is searchable and indexed.
        assertThat(memory.read(bob)).contains("在杭州").contains("项目用 Java");
        List<KnowledgeHit> hits = memory.search(bob, "bob", "杭州", 10);
        assertThat(hits).extracting(KnowledgeHit::snippet).contains("在杭州");
        MemoryFact hangzhou = after.stream().filter(f -> f.text().equals("在杭州")).findFirst().orElseThrow();
        verify(index).changedPieces(eq("memory_fact"), eq(hangzhou.id()), eq("Bob 的记忆"),
                eq(List.of(new KnowledgeIndex.Piece("关于用户", "在杭州"))), eq("bob"), eq("a2"), isNull(), any());

        // Digests arrive with fresh ids and are not duplicated on a second import.
        List<MemoryDigest> digests = memory.digests(bob);
        assertThat(digests).singleElement().satisfies(d -> {
            assertThat(d.id()).isNotEqualTo("old-d");
            assertThat(d.digestText()).isEqualTo("- 聊了杭州");
        });
        MemoryPortability.Import again = memory.importMemory(bob, "bob", "merge", file);
        assertThat(again.added()).isZero();
        assertThat(again.updated()).isZero();
        assertThat(again.skipped()).isEqualTo(6);
        assertThat(memory.digests(bob)).hasSize(1);

        // An imported pinned fact is protected from distilling like any person-written fact.
        modelAnswer = "DELETE|端口不能随便重启";
        memory.consolidate(bob, List.of(new ChatMessage("m1", "s1", MessageRole.USER, "随便聊聊", T2)));
        assertThat(memory.facts(bob)).anyMatch(f -> f.text().equals("端口不能随便重启"));
    }

    @Test
    void replaceClearsTheTargetFirstThenImports() {
        memory.addByPerson(bob, "bob", "旧事实", "要清掉的事实");
        store.save(new MemoryDigest("old-d", MemoryScope.AGENT, "a2", T1, T2, "m1", "m2", 2, "- 旧分段",
                MemoryDigest.Status.PRODUCED, T1));
        MemoryPortability.File file = file(
                List.of(digest("new-d", "- 新分段")),
                List.of(fact("f1", "用户偏好", "新事实一", null, true, "alice"),
                        fact("f2", "项目理解", "新事实二", "chat:s1", false, "model")));

        MemoryPortability.Import result = memory.importMemory(bob, "bob", "replace", file);

        assertThat(result.added()).isEqualTo(2);
        assertThat(result.updated()).isZero();
        assertThat(result.skipped()).isZero();
        assertThat(memory.facts(bob)).extracting(MemoryFact::text)
                .containsExactlyInAnyOrder("新事实一", "新事实二");
        assertThat(memory.facts(bob)).noneMatch(f -> f.text().equals("要清掉的事实"));
        assertThat(memory.digests(bob)).singleElement()
                .satisfies(d -> assertThat(d.digestText()).isEqualTo("- 新分段"));
        assertThat(memory.read(bob)).contains("新事实一").doesNotContain("要清掉的事实");
        // The replaced fact and digest stay as rows with their delete marks.
        MemoryFact old = store.facts.values().stream().filter(f -> f.text().equals("要清掉的事实"))
                .findFirst().orElseThrow();
        assertThat(old).satisfies(f -> {
            assertThat(f.deletedAt()).isNotNull();
            assertThat(f.deletedBy()).isEqualTo("bob");
            assertThat(f.deleteReason()).contains("import replace");
        });
        assertThat(store.listIncludingDeleted(MemoryScope.AGENT, "a2")).extracting(MemoryFact::text)
                .contains("要清掉的事实", "新事实一", "新事实二");
        assertThat(store.digests).containsKey("old-d");
        assertThat(store.digestMarks).containsKey("old-d");
        assertThat(store.digestMarks.get("old-d")).satisfies(m -> {
            assertThat(m.by()).isEqualTo("bob");
            assertThat(m.reason()).contains("import replace");
            assertThat(m.at()).isNotNull();
        });

        assertThatThrownBy(() -> memory.importMemory(bob, "bob", "append", file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("merge");
    }

    @Test
    void anInvalidFileWritesNothing() {
        memory.addByPerson(bob, "bob", "用户偏好", "原有事实");
        int facts = store.facts.size();
        int events = store.events.size();
        int digests = store.digests.size();

        assertThatThrownBy(() -> memory.importMemory(bob, "bob", "merge", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("空的");
        assertThatThrownBy(() -> memory.importMemory(bob, "bob", "merge",
                new MemoryPortability.File(2, T1, null, List.of(), List.of(), null, List.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("版本不受支持");
        assertThatThrownBy(() -> memory.importMemory(bob, "bob", "merge",
                new MemoryPortability.File(1, T1, null, List.of(), null, null, List.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("缺少 facts");
        assertThatThrownBy(() -> memory.importMemory(bob, "bob", "replace",
                file(List.of(), List.of(fact("f1", "用户偏好", "好的事实", null, false, "model"),
                        fact("f2", "用户偏好", "   ", null, false, "model")))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("空的记忆");
        assertThatThrownBy(() -> memory.importMemory(bob, "bob", "replace",
                new MemoryPortability.File(1, T1, null, java.util.Collections.singletonList(null),
                        List.of(fact("f1", "用户偏好", "好的事实", null, false, "model")), null, List.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("提炼记录是空的");

        assertThat(store.facts).hasSize(facts);
        assertThat(store.events).hasSize(events);
        assertThat(store.digests).hasSize(digests);
        assertThat(memory.facts(bob)).extracting(MemoryFact::text).containsExactly("原有事实");
    }

    @Test
    void onlyTheOwnerCanExportOrImport() {
        Map<String, Agent> rows = new LinkedHashMap<>();
        rows.put("a1", ada);
        AgentStore agents = new AgentStore() {
            @Override public Agent create(Agent a) { rows.put(a.id(), a); return a; }
            @Override public Optional<Agent> find(String id) { return Optional.ofNullable(rows.get(id)); }
            @Override public List<Agent> list() { return List.copyOf(rows.values()); }
            @Override public void update(Agent a) { rows.put(a.id(), a); }
        };
        AgentService service = new AgentService(agents, mock(com.superagent.agent.chat.ChatService.class),
                mock(SkillService.class), null, mock(AgentMemberStore.class), null, null, mock(PeopleDirectory.class));
        MemoryExportDto dto = MemoryExportDto.from(file(List.of(), List.of(
                fact("f1", "用户偏好", "回答用中文", null, false, "model"))));

        assertThatThrownBy(() -> service.exportMemory("a1", "bob"))
                .isInstanceOf(AgentNotFoundException.class);
        assertThatThrownBy(() -> service.importMemory("a1", "bob", "merge", dto))
                .isInstanceOf(AgentNotFoundException.class);
    }

    private static MemoryPortability.File file(List<MemoryPortability.Digest> digests,
                                               List<MemoryPortability.Fact> facts) {
        return new MemoryPortability.File(MemoryPortability.VERSION, T2,
                new MemoryPortability.Source("other", "AGENT", "old", "Old"), digests, facts, "旧摘要", List.of());
    }

    private static MemoryPortability.Digest digest(String id, String text) {
        return new MemoryPortability.Digest(id, T1, T2, "m1", "m2", 2, text, "PRODUCED", T1);
    }

    private static MemoryPortability.Fact fact(String id, String category, String text, String sourceRef,
                                               boolean pinned, String createdBy) {
        return new MemoryPortability.Fact(id, category, text, sourceRef, 0.8, pinned, createdBy, createdBy, T1, T1,
                null, 0);
    }
}
