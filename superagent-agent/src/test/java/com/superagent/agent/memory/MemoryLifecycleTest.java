package com.superagent.agent.memory;

import com.superagent.agent.log.AgentLogService;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.chat.SessionStatus;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryScope;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The second phase's rules: relevant facts injected, uses counted, and facts past their keep dropped. */
class MemoryLifecycleTest {

    private final InMemoryMemory store = new InMemoryMemory();
    private final Agent agent = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, Instant.now(), Instant.now());
    private final AgentMemoryService memory = new AgentMemoryService(null, null, null, store, store, store, null, null,
            List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));

    private MemoryFact fact(String text, String category, MemoryFact.Status status, boolean pinned, Instant at) {
        return new MemoryFact(java.util.UUID.randomUUID().toString(), MemoryScope.AGENT, "a1", category, text,
                status, null, 0.7, pinned, pinned ? "alice" : "model", null, at, at, null, 0);
    }

    @Test
    void whatGetsUsedIsCounted() {
        MemoryFact f = store.save(fact("部署脚本在 /deploy", "项目理解", MemoryFact.Status.ACTIVE, false,
                Instant.now()));
        assertThat(memory.search(agent, "alice", "部署", 8)).hasSize(1);
        assertThat(store.facts.get(f.id()).useCount()).isEqualTo(1);
        assertThat(store.facts.get(f.id()).lastUsedAt()).isNotNull();
    }

    @Test
    void cleanupDropsWhatItsRetentionRanOutAndKeepsWhatAPersonWrote() {
        com.superagent.core.agent.AgentStore agents = mock(com.superagent.core.agent.AgentStore.class);
        when(agents.find("a1")).thenReturn(Optional.of(agent));
        var memory = new AgentMemoryService(agents, null, null, store, store, store, null, null, List.of(),
                10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        Instant old = Instant.now().minus(Duration.ofDays(200));
        MemoryFact active = store.save(fact("看板项目给 A 客户", "项目理解", MemoryFact.Status.ACTIVE, false, old));
        MemoryFact unused = store.save(fact("很久以前记的噪音", "其他", MemoryFact.Status.ACTIVE, false, old));
        MemoryFact pinned = store.save(fact("人写的，一直留着", "工作约定", MemoryFact.Status.ACTIVE, true, old));
        MemoryFact used = store.save(fact("用过的事实", "用户偏好", MemoryFact.Status.ACTIVE, false, old));
        store.save(fact("被替代的旧事实", "项目理解", MemoryFact.Status.SUPERSEDED, false,
                Instant.now().minus(Duration.ofDays(120))));
        store.save(fact("刚替代的旧事实", "项目理解", MemoryFact.Status.SUPERSEDED, false, Instant.now()));
        store.used(used.id(), Instant.now());
        memory.regenerateSummary(agent);

        int[] done = memory.cleanup();

        // Both model-written facts nobody ever used are past 180 days; the person's and the used one stay.
        assertThat(store.facts).containsKeys(pinned.id(), used.id())
                .doesNotContainKeys(active.id(), unused.id());
        assertThat(store.facts.values()).filteredOn(f -> f.status() == MemoryFact.Status.SUPERSEDED)
                .hasSize(1); // only the fresh one
        assertThat(done[0]).isEqualTo(3); // two unused active ones and the superseded one past 90 days
        assertThat(done[1]).isEqualTo(1); // its summary was rendered again
        assertThat(memory.read(agent)).contains("人写的，一直留着", "用过的事实")
                .doesNotContain("看板项目给 A 客户", "很久以前记的噪音");
    }

    @Test
    void relatedFactsAreInjectedOnlyWhenTurnedOnAndNotTwice() {
        store.save(fact("部署脚本在 /deploy", "项目理解", MemoryFact.Status.ACTIVE, false, Instant.now()));
        store.save(fact("回答用中文", "用户偏好", MemoryFact.Status.ACTIVE, false, Instant.now()));
        store.save(new com.superagent.core.memory.MemorySummary(MemoryScope.AGENT, "a1",
                "# Ada 的记忆\n\n## 用户偏好\n- 回答用中文", Instant.now()));
        ChatStore chats = mock(ChatStore.class);
        ChatSession session = new ChatSession("s1", "部署", null, null, null, "a1", SessionStatus.ACTIVE,
                Instant.now(), Instant.now());
        when(chats.listSessionsByAgent("a1")).thenReturn(List.of(session));
        when(chats.listMessages("s1")).thenReturn(List.of(
                new ChatMessage("m0", "s1", MessageRole.ASSISTANT, "在", Instant.now()),
                new ChatMessage("m1", "s1", MessageRole.USER, "部署脚本", Instant.now())));
        var service = new AgentMemoryService(null, chats, null, store, store, store, null, null, List.of(), 10, 2, 30, 3,
                "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        // Off by default: the summary alone, as before.
        String plain = service.context(agent, List.of("m1"), "alice");
        assertThat(plain).contains("回答用中文").doesNotContain("相关记忆", "部署脚本在 /deploy");

        service.autoInject = true;
        String injected = service.context(agent, List.of("m1"), "alice");
        assertThat(injected).contains("## 相关记忆", "- [项目理解] 部署脚本在 /deploy")
                .doesNotContain("- [用户偏好] 回答用中文"); // already in the summary
    }

    @Test
    void companyMemoryReachesEverySessionAndSearch() {
        store.save(new MemoryFact(java.util.UUID.randomUUID().toString(), MemoryScope.COMPANY, "acme", "工作约定",
                "金额保留两位", MemoryFact.Status.ACTIVE, null, 1.0, true, "admin", null, Instant.now(), Instant.now(),
                null, 0));
        var company = mock(com.superagent.platform.memory.CompanyMemoryService.class);
        when(company.summary()).thenReturn("# 公司记忆\n\n## 工作约定\n- 金额保留两位");
        when(company.canRead("alice")).thenReturn(true);
        ChatStore chats = mock(ChatStore.class);
        when(chats.listSessionsByAgent("a1")).thenReturn(List.of());
        var service = new AgentMemoryService(null, chats, null, store, store, store, null, null, List.of(), 10, 2, 30, 3,
                "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        service.setCompanyMemory(company);

        com.superagent.core.tenant.TenantContext.run("acme", () -> {
            // Every new session is told the company's conventions before its own memory.
            assertThat(service.context(agent, List.of(), "alice")).startsWith("# 公司记忆").contains("金额保留两位");
            // And the company facts are searchable alongside the agent's own.
            assertThat(service.search(agent, "alice", "金额", 8))
                    .extracting(com.superagent.core.knowledge.KnowledgeHit::title)
                    .containsExactly("公司记忆");
        });
    }
}
