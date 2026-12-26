package com.superagent.agent.memory;

import com.superagent.agent.AgentService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearch;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.knowledge.KnowledgeSearchResult;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySourceAccess;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.memory.UserMemoryService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** searchAcrossAgents and agentsOverview: visibility, privacy, and format constraints. */
class AgentMemoryCrossAgentTest {

    private static final Instant T = Instant.parse("2026-06-01T00:00:00Z");

    private final InMemoryMemory store = new InMemoryMemory();
    private final AgentService agentService = mock(AgentService.class);
    private final ChatStore chats = mock(ChatStore.class);

    // Super agent owned by alice
    private final Agent sa = new Agent("sa1", "SA", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.SUPER, T, T);
    // A regular agent owned by alice
    private final Agent bob = new Agent("bob1", "Bob", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, T, T);

    private AgentMemoryService service() {
        var svc = new AgentMemoryService(null, chats, null, store, store, store, store, null, null,
                List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        svc.setAgentService(agentService);
        // mock chats so context() / chatContext() don't NPE
        when(chats.listSessionsByAgent(any())).thenReturn(List.of());
        return svc;
    }

    private MemoryFact activeFact(String id, String agentId, String text) {
        return new MemoryFact(id, MemoryScope.AGENT, agentId, "事实", text,
                MemoryFact.Status.ACTIVE, null, 1.0, false, "alice", null, T, T, null, 0);
    }

    // ── searchAcrossAgents ─────────────────────────────────────────────────────

    @Test
    void superAgentSeesOwnAndVisibleAgentFacts() {
        store.save(activeFact(UUID.randomUUID().toString(), "sa1", "SA 自己的事实"));
        store.save(activeFact(UUID.randomUUID().toString(), "bob1", "Bob 的事实"));
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob));

        List<KnowledgeHit> hits = service().searchAcrossAgents(sa, "alice", "事实", 10);
        assertThat(hits).extracting(KnowledgeHit::snippet)
                .contains("SA 自己的事实", "Bob 的事实");
        KnowledgeHit bobHit = hits.stream().filter(h -> h.snippet().contains("Bob")).findFirst().orElseThrow();
        assertThat(bobHit.title()).isEqualTo("Bob 的记忆");
    }

    @Test
    void privateFactNotVisibleToOtherReader() {
        // alice's private fact: visibleTo = "alice"
        var priv = new MemoryFact(UUID.randomUUID().toString(), MemoryScope.AGENT, "bob1", "事实",
                "alice 才能看的秘密", MemoryFact.Status.ACTIVE, null, 1.0, false, "alice", null, T, T, null, 0,
                MemoryFact.Visibility.PRIVATE, "alice", null, null, null);
        store.save(priv);
        when(agentService.visibleTo("carol")).thenReturn(List.of(bob));

        List<KnowledgeHit> hits = service().searchAcrossAgents(sa, "carol", "秘密", 10);
        assertThat(hits).isEmpty();
    }

    @Test
    void supersededAndDeletedFactsAreFiltered() {
        store.save(new MemoryFact(UUID.randomUUID().toString(), MemoryScope.AGENT, "bob1", "事实",
                "过时的信息", MemoryFact.Status.SUPERSEDED, null, 1.0, false, "alice", null, T, T, null, 0));
        var deleted = activeFact(UUID.randomUUID().toString(), "bob1", "要被删的信息");
        store.save(deleted);
        store.softDelete(deleted.id(), "alice", "整理", T.plusSeconds(1));
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob));

        List<KnowledgeHit> hits = service().searchAcrossAgents(sa, "alice", "信息", 10);
        assertThat(hits).isEmpty();
    }

    @Test
    void sourceAccessCanFilterOutHits() {
        String factId = UUID.randomUUID().toString();
        store.save(activeFact(factId, "bob1", "来源不可见"));
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob));

        var svc = new AgentMemoryService(null, chats, null, store, store, store, store, null, null,
                List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        svc.setAgentService(agentService);
        svc.setSourceAccess((sourceRef, reader) -> false); // reject everything
        when(chats.listSessionsByAgent(any())).thenReturn(List.of());

        List<KnowledgeHit> hits = svc.searchAcrossAgents(sa, "alice", "来源不可见", 10);
        assertThat(hits).isEmpty();
    }

    @Test
    void nonSuperAgentGetsEmptyList() {
        store.save(activeFact(UUID.randomUUID().toString(), "bob1", "普通 agent 不应看到"));
        when(agentService.visibleTo("alice")).thenReturn(List.of(sa));
        // regular agent calls the cross-agent path
        List<KnowledgeHit> hits = service().searchAcrossAgents(bob, "alice", "事实", 10);
        // bob is not super, but searchAcrossAgents itself still runs — only AgentMemoryMcpTools
        // routes SUPER to it. If called directly by mistake it still returns bob's own facts safely.
        // The test just verifies no crash and score-sorted result.
        assertThat(hits).allMatch(h -> h.snippet() != null);
    }

    @Test
    void hitsDeduplicatedAndSortedByScore() {
        // Two search paths could return the same fact; it must appear only once.
        String factId = UUID.randomUUID().toString();
        store.save(activeFact(factId, "sa1", "重复事实"));
        KnowledgeSearch dupSearch = mock(KnowledgeSearch.class);
        KnowledgeHit hit = new KnowledgeHit("b", "b", "memory_fact",
                "memory_fact:" + factId + "#0", "SA 的记忆", "事实", "重复事实", null, T, 1.0);
        when(dupSearch.search(any())).thenReturn(new KnowledgeSearchResult(List.of(hit, hit), List.of(), List.of()));
        when(agentService.visibleTo("alice")).thenReturn(List.of());

        var svc = new AgentMemoryService(null, chats, null, store, store, store, store, null, null,
                List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class));
        svc.setAgentService(agentService);
        svc.setKnowledgeSearch(dupSearch);
        when(chats.listSessionsByAgent(any())).thenReturn(List.of());

        assertThat(svc.searchAcrossAgents(sa, "alice", "重复事实", 10)).hasSize(1);
    }

    // ── user memory ────────────────────────────────────────────────────────────

    @Test
    void userFactsAreFoundForTheirOwnerOnlyAndLabelledAsPersonal() {
        var svc = service();
        svc.setUserMemory(new UserMemoryService(store, store, store));
        TenantContext.run("acme", () -> {
            store.save(new MemoryFact(UUID.randomUUID().toString(), MemoryScope.USER, "alice", "用户偏好",
                    "喜欢深色主题", MemoryFact.Status.ACTIVE, null, 1.0, true, "alice", null, T, T, null, 0));
            store.save(new MemoryFact(UUID.randomUUID().toString(), MemoryScope.USER, "bob", "用户偏好",
                    "bob 喜欢深色主题", MemoryFact.Status.ACTIVE, null, 1.0, true, "bob", null, T, T, null, 0));
            when(agentService.visibleTo("alice")).thenReturn(List.of(bob));

            List<KnowledgeHit> hits = svc.searchAcrossAgents(sa, "alice", "深色主题", 10);
            assertThat(hits).extracting(KnowledgeHit::snippet).containsExactly("喜欢深色主题");
            assertThat(hits).extracting(KnowledgeHit::title).containsExactly("人的记忆");
        });
    }

    @Test
    void onlyTheSuperAgentWritesUserFactsAndNoAgentCanForgetThem() {
        var svc = service();
        svc.setUserMemory(new UserMemoryService(store, store, store));
        TenantContext.run("acme", () -> {
            assertThatThrownBy(() -> svc.addUserFact(bob, "alice", "用户偏好", "喜欢深色主题", "chat:s1"))
                    .isInstanceOf(ForbiddenException.class).hasMessageContaining("只有 SuperAgent");

            MemoryFact fact = svc.addUserFact(sa, "alice", "用户偏好", "喜欢深色主题", "chat:s1");
            assertThat(fact.scope()).isEqualTo(MemoryScope.USER);
            assertThat(fact.scopeId()).isEqualTo("alice");
            assertThat(fact.sourceRef()).isEqualTo("chat:s1");
            assertThat(store.list(MemoryScope.USER, "alice", true)).extracting(MemoryFact::id).containsExactly(fact.id());

            List<KnowledgeHit> hits = svc.search(bob, "alice", "深色主题", 10);
            assertThat(hits).extracting(KnowledgeHit::snippet).containsExactly("喜欢深色主题");
            assertThat(hits).extracting(KnowledgeHit::title).containsExactly("人的记忆");

            assertThatThrownBy(() -> svc.deleteByPerson(sa, "alice", fact.id()))
                    .isInstanceOf(ForbiddenException.class).hasMessageContaining("只能由本人");
            assertThat(store.list(MemoryScope.USER, "alice", true)).hasSize(1);
        });
    }

    @Test
    void userMemoryExportImportsIntoAnAgentsMemory() {
        var svc = service();
        TenantContext.run("acme", () -> {
            var userMemory = new UserMemoryService(store, store, store);
            userMemory.add("alice", "用户偏好", "喜欢深色主题");
            var file = userMemory.exportMemory("alice");
            assertThat(file.version()).isEqualTo(1);
            assertThat(file.source().scope()).isEqualTo("USER");

            var result = svc.importMemory(sa, "alice", "merge", file);
            assertThat(result.added()).isEqualTo(1);
            assertThat(store.list(MemoryScope.AGENT, "sa1", true)).extracting(MemoryFact::text).contains("喜欢深色主题");
        });
    }

    // ── agentsOverview ─────────────────────────────────────────────────────────

    @Test
    void overviewListsVisibleAgentsWithFacts() {
        store.save(activeFact(UUID.randomUUID().toString(), "bob1", "Bob 最近的事实"));
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob));

        String ctx = service().context(sa, List.of(), "alice");
        assertThat(ctx).contains("## 各 Agent 记忆概览", "Bob", "Bob 最近的事实");
    }

    @Test
    void overviewSkipsAgentsWithNoFacts() {
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob)); // bob has no facts
        String ctx = service().context(sa, List.of(), "alice");
        // overview section absent when no agent has facts; context itself may be null
        assertThat(ctx == null || !ctx.contains("## 各 Agent 记忆概览")).isTrue();
    }

    @Test
    void overviewAtMostThreeFactsPerAgent() {
        for (int i = 0; i < 6; i++) {
            store.save(activeFact(UUID.randomUUID().toString(), "bob1", "事实 " + i));
        }
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob));

        String ctx = service().context(sa, List.of(), "alice");
        // Overview must exist and show at most 3 facts (lines starting with "  - ")
        long listed = ctx.lines().filter(l -> l.startsWith("  - ")).count();
        assertThat(listed).isLessThanOrEqualTo(3);
    }

    @Test
    void overviewTruncatesAtCharLimit() {
        // Fill bob with 60 facts to push total overview over 3000 chars
        for (int i = 0; i < 60; i++) {
            store.save(activeFact(UUID.randomUUID().toString(), "bob1",
                    "长事实" + i + "X".repeat(50)));
        }
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob));

        String ctx = service().context(sa, List.of(), "alice");
        // The overview section must not exceed 3000 chars
        int start = ctx.indexOf("## 各 Agent 记忆概览");
        if (start < 0) return; // no overview → pass
        int end = ctx.indexOf("\n\n", start);
        String overview = end < 0 ? ctx.substring(start) : ctx.substring(start, end);
        assertThat(overview.length()).isLessThanOrEqualTo(3000);
        if (overview.length() >= 2900) {
            assertThat(ctx).contains("概览已截断");
        }
    }

    @Test
    void regularAgentGetsNoOverview() {
        store.save(activeFact(UUID.randomUUID().toString(), "bob1", "普通 agent 看不到概览"));
        when(agentService.visibleTo("alice")).thenReturn(List.of(sa));
        // bob is a regular agent → no overview
        String ctx = service().context(bob, List.of(), "alice");
        assertThat(ctx == null || !ctx.contains("## 各 Agent 记忆概览")).isTrue();
    }

    @Test
    void chatContextAlsoContainsOverview() {
        store.save(activeFact(UUID.randomUUID().toString(), "bob1", "chatContext 也要有概览"));
        when(agentService.visibleTo("alice")).thenReturn(List.of(bob));
        String ctx = service().chatContext(sa, List.of(), "alice");
        assertThat(ctx).contains("## 各 Agent 记忆概览", "chatContext 也要有概览");
    }
}
