package com.superagent.platform.memory;

import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySummary;
import com.superagent.core.memory.MemorySummaryStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Company memory: curated facts, the summary every agent reads, and the audit of who changed what. */
class CompanyMemoryServiceTest {

    /** The three memory stores in maps, scoped by company like the real ones. */
    private static final class InMemory implements MemoryFactStore, MemorySummaryStore, MemoryEventStore {
        final Map<String, MemoryFact> facts = new LinkedHashMap<>();
        final Map<String, MemorySummary> summaries = new HashMap<>();
        final List<MemoryEvent> events = new ArrayList<>();

        @Override public Optional<MemoryFact> find(String id) { return Optional.ofNullable(facts.get(id)); }
        @Override public List<MemoryFact> list(MemoryScope scope, String scopeId, boolean activeOnly) {
            return facts.values().stream()
                    .filter(f -> f.scope() == scope && f.scopeId().equals(scopeId))
                    .filter(f -> !activeOnly || f.status() == MemoryFact.Status.ACTIVE)
                    .sorted(Comparator.comparing(MemoryFact::updatedAt).reversed()).toList();
        }
        @Override public List<MemoryFact> listAll(MemoryScope scope, int limit) {
            return facts.values().stream().filter(f -> f.scope() == scope && f.status() == MemoryFact.Status.ACTIVE)
                    .limit(limit).toList();
        }
        @Override public MemoryFact save(MemoryFact f) { facts.put(f.id(), f); return f; }
        @Override public void delete(String id) { facts.remove(id); }
        @Override public int countActive(MemoryScope scope, String scopeId) {
            return (int) facts.values().stream().filter(f -> f.scope() == scope && f.scopeId().equals(scopeId))
                    .filter(f -> f.status() == MemoryFact.Status.ACTIVE).count();
        }
        @Override public List<MemoryFact> search(MemoryScope scope, String scopeId, String query, int limit) {
            return list(scope, scopeId, true).stream().filter(f -> f.text().contains(query)).limit(limit).toList();
        }
        @Override public List<MemoryFact> stale(MemoryScope scope, Instant before, int limit) { return List.of(); }
        @Override public List<MemoryFact> inactiveBefore(Instant before, int limit) { return List.of(); }
        @Override public void used(String id, Instant at) { }

        @Override public Optional<MemorySummary> find(MemoryScope scope, String scopeId) {
            return Optional.ofNullable(summaries.get(scope + ":" + scopeId));
        }
        @Override public MemorySummary save(MemorySummary s) { summaries.put(s.scope() + ":" + s.scopeId(), s); return s; }
        @Override public void delete(MemoryScope scope, String scopeId) { summaries.remove(scope + ":" + scopeId); }

        @Override public void append(MemoryEvent e) { events.add(e); }
        @Override public List<MemoryEvent> recent(MemoryScope scope, String scopeId, int limit) {
            return events.stream().filter(e -> e.scope() == scope && e.scopeId().equals(scopeId)).limit(limit).toList();
        }
    }

    private final InMemory store = new InMemory();
    private final com.superagent.core.agent.AgentStore agents = org.mockito.Mockito.mock(
            com.superagent.core.agent.AgentStore.class);
    private final com.superagent.core.project.ProjectStore projects = org.mockito.Mockito.mock(
            com.superagent.core.project.ProjectStore.class);
    private final CompanyMemoryService memory = new CompanyMemoryService(store, store, store, agents, projects);

    @Test
    void factsAreCuratedAndTheSummaryFollowsThem() {
        TenantContext.run("acme", () -> {
            MemoryFact first = memory.add("admin", "工作约定", "  对外报价金额保留两位小数  ");
            memory.add("admin", "术语", "GMV 指成交总额");

            assertThat(first.pinned()).isTrue(); // a company fact is a policy: no model ever rewrites it
            assertThat(first.text()).isEqualTo("对外报价金额保留两位小数");
            assertThat(memory.facts()).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder("对外报价金额保留两位小数", "GMV 指成交总额");
            assertThat(memory.summary()).startsWith("# 公司记忆").contains("## 工作约定\n- 对外报价金额保留两位小数")
                    .contains("## 术语\n- GMV 指成交总额");

            memory.update("admin2", first.id(), "工作约定", "对外报价金额保留两位小数，四舍五入");
            assertThat(memory.summary()).contains("四舍五入").doesNotContain("- 对外报价金额保留两位小数\n");
            assertThat(store.events).extracting(MemoryEvent::action)
                    .containsExactly(MemoryEvent.Action.ADD, MemoryEvent.Action.ADD, MemoryEvent.Action.UPDATE);

            memory.delete("admin2", first.id());
            assertThat(memory.facts()).extracting(MemoryFact::text).containsExactly("GMV 指成交总额");
            assertThat(memory.summary()).doesNotContain("报价");
            memory.delete("admin2", memory.facts().get(0).id());
            assertThat(memory.summary()).isNull(); // nothing left to tell agents
        });
    }

    @Test
    void whatAnAdministratorWritesIsValidated() {
        TenantContext.run("acme", () -> {
            assertThatThrownBy(() -> memory.add("admin", "工作约定", " "))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("请填写");
            assertThatThrownBy(() -> memory.add("admin", "x".repeat(40), "y"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("类别名");
            assertThatThrownBy(() -> memory.add("admin", "工作约定", "y".repeat(501)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("500");
            assertThat(memory.summary()).isNull();
            assertThat(store.events).isEmpty(); // nothing was recorded either
        });
    }

    @Test
    void anotherCompanysFactCannotBeEditedThroughHere() {
        TenantContext.run("acme", () -> memory.add("admin", "工作约定", "金额保留两位"));
        String id = store.facts.keySet().iterator().next();
        // Another company sees nothing of it, and its id is "not found" there rather than editable.
        TenantContext.run("other", () -> {
            assertThatThrownBy(() -> memory.update("admin", id, "工作约定", "改掉"))
                    .hasMessageContaining("没有这一条");
            assertThatThrownBy(() -> memory.delete("admin", id)).hasMessageContaining("没有这一条");
            assertThat(store.facts.get(id).status()).isEqualTo(MemoryFact.Status.ACTIVE); // untouched
        });
    }

    private MemoryFact shared(String scope, String scopeId, String category, String text) {
        Instant now = Instant.now();
        return new MemoryFact(java.util.UUID.randomUUID().toString(), MemoryScope.valueOf(scope), scopeId, category,
                text, MemoryFact.Status.ACTIVE, null, 0.7, false, "model", null, now, now, null, 0);
    }

    @Test
    void whatSeveralAgentsOrProjectsLearnedOnTheirOwnIsAnInsightUntilTheCompanyAdoptsIt() {
        org.mockito.Mockito.when(agents.find("a1")).thenReturn(Optional.of(new com.superagent.core.agent.Agent("a1",
                "Ada", null, null, null, null, com.superagent.core.agent.AgentStatus.ACTIVE, "alice",
                com.superagent.core.agent.AgentKind.STANDARD, Instant.now(), Instant.now())));
        org.mockito.Mockito.when(agents.find("a2")).thenReturn(Optional.of(new com.superagent.core.agent.Agent("a2",
                "Bo", null, null, null, null, com.superagent.core.agent.AgentStatus.ACTIVE, "bob",
                com.superagent.core.agent.AgentKind.STANDARD, Instant.now(), Instant.now())));
        org.mockito.Mockito.when(projects.find("p1")).thenReturn(Optional.of(new com.superagent.core.project.Project(
                "p1", "看板", null, "ada", com.superagent.core.project.ProjectStatus.ACTIVE, Instant.now(),
                Instant.now(), null)));
        store.save(shared("AGENT", "a1", "工作约定", "提交信息用英文。"));
        store.save(shared("AGENT", "a2", "工作约定", "提交信息用英文"));
        store.save(shared("PROJECT", "p1", "工作约定", "提交信息 用英文"));
        store.save(shared("AGENT", "a1", "其他", "只在一个 Agent 里出现过"));

        TenantContext.run("acme", () -> {
            var insights = memory.insights();
            assertThat(insights).singleElement().satisfies(i -> {
                assertThat(i.text()).startsWith("提交信息用英文");
                assertThat(i.category()).isEqualTo("工作约定");
                assertThat(i.sources()).extracting(CompanyMemoryService.Insight.Source::name)
                        .containsExactlyInAnyOrder("Ada", "Bo", "看板");
            });

            // Adopted: it stops being an insight and becomes what every agent is told.
            memory.promote("admin", insights.get(0).text());
            assertThat(memory.summary()).contains("提交信息用英文");
            assertThat(store.events).extracting(MemoryEvent::action).contains(MemoryEvent.Action.ADD,
                    MemoryEvent.Action.PROMOTE);
            assertThat(memory.insights()).isEmpty();
            assertThatThrownBy(() -> memory.promote("admin", "提交信息用英文。")) // gone from the list: refused
                    .isInstanceOf(IllegalArgumentException.class);
        });
    }
}
