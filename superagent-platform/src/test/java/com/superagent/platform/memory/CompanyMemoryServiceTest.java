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

    /** The three memory stores in maps, scoped by company like the real ones. Dropped rows stay marked. */
    private static final class InMemory implements MemoryFactStore, MemorySummaryStore, MemoryEventStore {
        record Mark(String by, String reason, Instant at) {}
        final Map<String, MemoryFact> facts = new LinkedHashMap<>();
        final Map<String, MemorySummary> summaries = new HashMap<>();
        final Map<String, Mark> summaryMarks = new HashMap<>();
        final List<MemoryEvent> events = new ArrayList<>();

        @Override public Optional<MemoryFact> find(String id) {
            return Optional.ofNullable(facts.get(id)).filter(f -> !f.deleted());
        }
        @Override public List<MemoryFact> list(MemoryScope scope, String scopeId, boolean activeOnly) {
            return facts.values().stream()
                    .filter(f -> !f.deleted() && f.scope() == scope && f.scopeId().equals(scopeId))
                    .filter(f -> !activeOnly || f.status() == MemoryFact.Status.ACTIVE)
                    .sorted(Comparator.comparing(MemoryFact::updatedAt).reversed()).toList();
        }
        @Override public List<MemoryFact> listAll(MemoryScope scope, int limit) {
            return facts.values().stream()
                    .filter(f -> !f.deleted() && f.scope() == scope && f.status() == MemoryFact.Status.ACTIVE)
                    .limit(limit).toList();
        }
        @Override public MemoryFact save(MemoryFact f) { facts.put(f.id(), f); return f; }
        @Override public void softDelete(String id, String by, String reason, Instant at) {
            MemoryFact f = facts.get(id);
            if (f != null && !f.deleted()) facts.put(id, f.withDeleted(by, reason, at));
        }
        @Override public List<MemoryFact> listIncludingDeleted(MemoryScope scope, String scopeId) {
            return facts.values().stream()
                    .filter(f -> f.scope() == scope && f.scopeId().equals(scopeId))
                    .sorted(Comparator.comparing(MemoryFact::updatedAt).reversed()).toList();
        }
        @Override public int countActive(MemoryScope scope, String scopeId) {
            return (int) facts.values().stream()
                    .filter(f -> !f.deleted() && f.scope() == scope && f.scopeId().equals(scopeId))
                    .filter(f -> f.status() == MemoryFact.Status.ACTIVE).count();
        }
        @Override public List<MemoryFact> search(MemoryScope scope, String scopeId, String query, int limit) {
            return list(scope, scopeId, true).stream().filter(f -> f.text().contains(query)).limit(limit).toList();
        }
        @Override public List<MemoryFact> stale(MemoryScope scope, Instant before, int limit) { return List.of(); }
        @Override public List<MemoryFact> inactiveBefore(Instant before, int limit) { return List.of(); }
        @Override public void used(String id, Instant at) { }

        @Override public Optional<MemorySummary> find(MemoryScope scope, String scopeId) {
            String key = scope + ":" + scopeId;
            return summaryMarks.containsKey(key) ? Optional.empty() : Optional.ofNullable(summaries.get(key));
        }
        @Override public MemorySummary save(MemorySummary s) {
            String key = s.scope() + ":" + s.scopeId();
            summaryMarks.remove(key);
            summaries.put(key, s);
            return s;
        }
        @Override public void softDelete(MemoryScope scope, String scopeId, String by, String reason, Instant at) {
            String key = scope + ":" + scopeId;
            if (summaries.containsKey(key)) summaryMarks.putIfAbsent(key, new Mark(by, reason, at));
        }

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
            assertThat(store.facts.get(first.id())).satisfies(f -> {
                assertThat(f.status()).isEqualTo(MemoryFact.Status.DELETED);
                assertThat(f.deletedAt()).isNotNull();
                assertThat(f.deletedBy()).isEqualTo("admin2");
                assertThat(f.deleteReason()).contains("user deleted");
            });
            assertThat(store.listIncludingDeleted(MemoryScope.COMPANY, "acme")).hasSize(2);
            memory.delete("admin2", memory.facts().get(0).id());
            assertThat(memory.summary()).isNull(); // nothing left to tell agents
            assertThat(store.facts.values()).allSatisfy(f -> assertThat(f.deletedAt()).isNotNull());
            assertThat(store.summaryMarks).containsKey("COMPANY:acme"); // the summary row stays marked deleted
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
    void memoryExportsAsAVersionedFileAndImportsByMergeOrReplace() {
        TenantContext.run("acme", () -> {
            memory.add("admin", "工作约定", "对外报价保留两位小数");
            memory.add("admin", "术语", "GMV 指成交总额");
            com.superagent.core.memory.MemoryPortability.File file = memory.exportMemory("admin");

            assertThat(file.version()).isEqualTo(com.superagent.core.memory.MemoryPortability.VERSION);
            assertThat(file.source()).isEqualTo(new com.superagent.core.memory.MemoryPortability.Source("acme",
                    "COMPANY", "acme", null));
            assertThat(file.digests()).isEmpty();
            assertThat(file.facts()).extracting(com.superagent.core.memory.MemoryPortability.Fact::text)
                    .containsExactlyInAnyOrder("对外报价保留两位小数", "GMV 指成交总额");
            assertThat(file.summary()).startsWith("# 公司记忆").contains("GMV 指成交总额");

            // Merge: duplicates are skipped, new facts are added; importing twice changes nothing.
            var first = memory.importMemory("admin", "merge", file);
            assertThat(first.added()).isZero();
            assertThat(first.skipped()).isEqualTo(2);
            var kept = file.facts().stream().filter(f -> f.text().equals("对外报价保留两位小数")).findFirst().orElseThrow();
            var withNew = new com.superagent.core.memory.MemoryPortability.File(1, Instant.now(), file.source(),
                    List.of(), List.of(
                            kept,
                            new com.superagent.core.memory.MemoryPortability.Fact("new", "术语", "ARR 指年经常性收入",
                                    null, 0.9, true, "alice", null, null, null, null, 0)),
                    null, List.of());
            var merged = memory.importMemory("admin", "merge", withNew);
            assertThat(merged.added()).isEqualTo(1);
            assertThat(merged.updated()).isZero();
            assertThat(merged.skipped()).isEqualTo(1);
            assertThat(memory.facts()).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder("对外报价保留两位小数", "GMV 指成交总额", "ARR 指年经常性收入");

            // Replace: old facts go away, the file's facts become the whole company memory.
            var replaced = memory.importMemory("admin", "replace", withNew);
            assertThat(replaced.added()).isEqualTo(2);
            assertThat(replaced.skipped()).isZero();
            assertThat(memory.facts()).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder("对外报价保留两位小数", "ARR 指年经常性收入");
            assertThat(memory.summary()).contains("ARR 指年经常性收入").doesNotContain("GMV");
            // Replaced old facts stay as rows with their delete marks.
            MemoryFact old = store.facts.values().stream().filter(f -> f.text().equals("GMV 指成交总额"))
                    .findFirst().orElseThrow();
            assertThat(old).satisfies(f -> {
                assertThat(f.deletedAt()).isNotNull();
                assertThat(f.deletedBy()).isEqualTo("admin");
                assertThat(f.deleteReason()).contains("import replace");
            });
            assertThat(store.listIncludingDeleted(MemoryScope.COMPANY, "acme")).hasSize(5);

            // An invalid file is rejected before anything is written.
            assertThatThrownBy(() -> memory.importMemory("admin", "merge",
                    new com.superagent.core.memory.MemoryPortability.File(2, Instant.now(), null, List.of(),
                            List.of(), null, List.of())))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("版本不受支持");
            assertThatThrownBy(() -> memory.importMemory("admin", "replace",
                    new com.superagent.core.memory.MemoryPortability.File(1, Instant.now(), null, List.of(),
                            List.of(new com.superagent.core.memory.MemoryPortability.Fact("x", "术语", " ",
                                    null, 0.9, true, "alice", null, null, null, null, 0)), null, List.of())))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("空的记忆");
            assertThatThrownBy(() -> memory.importMemory("admin", "append", file))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("merge");
            assertThat(memory.facts()).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder("对外报价保留两位小数", "ARR 指年经常性收入");
        });
    }

    @Test
    void crossCompanyImportBelongsToTheTargetAndLeavesTheSourceUnchanged() {
        com.superagent.core.chat.ChatStore chats = org.mockito.Mockito.mock(
                com.superagent.core.chat.ChatStore.class);
        com.superagent.core.task.TaskStore tasks = org.mockito.Mockito.mock(
                com.superagent.core.task.TaskStore.class);
        memory.setChats(chats);
        memory.setTasks(tasks);

        com.superagent.core.memory.MemoryPortability.File file = TenantContext.call("acme", () -> {
            memory.add("admin", "工作约定", "源公司的规矩");
            return memory.exportMemory("admin");
        });
        var withRef = new com.superagent.core.memory.MemoryPortability.File(1, Instant.now(), file.source(),
                List.of(), List.of(
                        file.facts().get(0),
                        new com.superagent.core.memory.MemoryPortability.Fact("f2", "项目理解", "引用了源公司的会话",
                                "chat:missing", 0.8, false, "model", null, null, null, null, 0)),
                null, List.of());

        var result = TenantContext.call("other", () -> memory.importMemory("admin", "merge", withRef));

        assertThat(result.added()).isEqualTo(2);
        assertThat(result.unresolvedRefs()).containsExactly("chat:missing");
        TenantContext.run("other", () -> {
            assertThat(memory.facts()).hasSize(2).allSatisfy(f -> {
                assertThat(f.scope()).isEqualTo(MemoryScope.COMPANY);
                assertThat(f.scopeId()).isEqualTo("other");
            });
            assertThat(memory.summary()).contains("源公司的规矩").contains("引用了源公司的会话");
        });
        TenantContext.run("acme", () -> {
            assertThat(memory.facts()).extracting(MemoryFact::text).containsExactly("源公司的规矩");
            assertThat(memory.summary()).contains("源公司的规矩").doesNotContain("引用了源公司的会话");
        });
    }

    @Test
    void exportAndImportFollowTheCompanyMemoryWritePermission() {
        CompanyMemoryPermissions denied = org.mockito.Mockito.mock(CompanyMemoryPermissions.class);
        org.mockito.Mockito.when(denied.permits(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(false);
        CompanyMemoryService restricted = new CompanyMemoryService(store, store, store, agents, projects, denied);
        TenantContext.run("acme", () -> {
            assertThatThrownBy(() -> restricted.exportMemory("member"))
                    .isInstanceOf(com.superagent.core.error.ForbiddenException.class);
            assertThatThrownBy(() -> restricted.importMemory("member", "merge",
                    new com.superagent.core.memory.MemoryPortability.File(1, Instant.now(), null, List.of(),
                            List.of(), null, List.of())))
                    .isInstanceOf(com.superagent.core.error.ForbiddenException.class);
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
            assertThat(store.facts.get(id).deletedAt()).isNull();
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
