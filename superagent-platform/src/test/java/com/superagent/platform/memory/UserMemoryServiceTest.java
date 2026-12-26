package com.superagent.platform.memory;

import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemoryPortability;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySummary;
import com.superagent.core.memory.MemorySummaryStore;
import com.superagent.core.error.NotFoundException;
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

/** User personal memory: facts only the user (or their SuperAgent) write; every assigned agent may read. */
class UserMemoryServiceTest {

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
    private final UserMemoryService memory = new UserMemoryService(store, store, store);

    @Test
    void factsAreIsolatedPerUserAndTheSummaryFollows() {
        TenantContext.run("acme", () -> {
            MemoryFact f1 = memory.add("alice", "用户偏好", "  喜欢简短的回复  ");
            memory.add("alice", "项目理解", "我在做的项目用 Java 21");
            memory.add("bob", "用户偏好", "bob 偏好详细解释");

            assertThat(f1.text()).isEqualTo("喜欢简短的回复");
            assertThat(f1.scope()).isEqualTo(MemoryScope.USER);
            assertThat(f1.scopeId()).isEqualTo("alice");
            assertThat(memory.facts("alice")).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder("喜欢简短的回复", "我在做的项目用 Java 21");
            assertThat(memory.facts("bob")).extracting(MemoryFact::text).containsExactly("bob 偏好详细解释");
            assertThat(memory.summary("alice")).startsWith("# 人的记忆").contains("## 用户偏好\n- 喜欢简短的回复");
            assertThat(memory.summary("bob")).contains("bob 偏好详细解释");

            memory.update("alice", f1.id(), "用户偏好", "喜欢言简意赅的回复");
            assertThat(memory.summary("alice")).contains("言简意赅").doesNotContain("简短的回复");
            assertThat(store.events).extracting(MemoryEvent::action)
                    .containsExactly(MemoryEvent.Action.ADD, MemoryEvent.Action.ADD,
                            MemoryEvent.Action.ADD, MemoryEvent.Action.UPDATE);

            memory.delete("alice", f1.id());
            assertThat(memory.facts("alice")).extracting(MemoryFact::text).containsExactly("我在做的项目用 Java 21");
            assertThat(memory.summary("alice")).doesNotContain("回复");
            assertThat(store.facts.get(f1.id())).satisfies(f -> {
                assertThat(f.status()).isEqualTo(MemoryFact.Status.DELETED);
                assertThat(f.deletedAt()).isNotNull();
                assertThat(f.deletedBy()).isEqualTo("alice");
            });
        });
    }

    @Test
    void summaryBecomesNullWhenNoFactsRemain() {
        TenantContext.run("acme", () -> {
            MemoryFact f = memory.add("alice", "偏好", "只有一条");
            assertThat(memory.summary("alice")).isNotNull();
            memory.delete("alice", f.id());
            assertThat(memory.summary("alice")).isNull();
            assertThat(store.summaryMarks).containsKey("USER:alice");
        });
    }

    @Test
    void inputValidationIsEnforced() {
        TenantContext.run("acme", () -> {
            assertThatThrownBy(() -> memory.add("alice", "偏好", " "))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("请填写");
            assertThatThrownBy(() -> memory.add("alice", "x".repeat(40), "y"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("类别名");
            assertThatThrownBy(() -> memory.add("alice", "偏好", "y".repeat(501)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("500");
            assertThat(memory.summary("alice")).isNull();
            assertThat(store.events).isEmpty();
        });
    }

    @Test
    void anotherUsersFactCannotBeEditedOrDeleted() {
        TenantContext.run("acme", () -> {
            memory.add("alice", "偏好", "alice 的记忆");
            String id = store.facts.keySet().iterator().next();
            assertThatThrownBy(() -> memory.update("bob", id, "偏好", "改掉"))
                    .isInstanceOf(NotFoundException.class).hasMessageContaining("没有这一条");
            assertThatThrownBy(() -> memory.delete("bob", id))
                    .isInstanceOf(NotFoundException.class).hasMessageContaining("没有这一条");
            assertThat(store.facts.get(id).status()).isEqualTo(MemoryFact.Status.ACTIVE);
        });
    }

    @Test
    void exportAndImportRoundTrip() {
        TenantContext.run("acme", () -> {
            memory.add("alice", "偏好", "喜欢简洁");
            memory.add("alice", "项目理解", "用的是 Java 21");
            MemoryPortability.File file = memory.exportMemory("alice");

            assertThat(file.version()).isEqualTo(MemoryPortability.VERSION);
            assertThat(file.source().scope()).isEqualTo("USER");
            assertThat(file.source().scopeId()).isEqualTo("alice");
            assertThat(file.facts()).extracting(MemoryPortability.Fact::text)
                    .containsExactlyInAnyOrder("喜欢简洁", "用的是 Java 21");
            assertThat(file.summary()).startsWith("# 人的记忆");

            var first = memory.importMemory("alice", "merge", file);
            assertThat(first.added()).isZero();
            assertThat(first.skipped()).isEqualTo(2);

            var withNew = new MemoryPortability.File(1, Instant.now(), file.source(),
                    List.of(), List.of(
                            file.facts().get(0),
                            new MemoryPortability.Fact("x", "关键事实", "新增的记忆",
                                    null, 0.9, true, "alice", null, null, null, null, 0)),
                    null, List.of());
            var merged = memory.importMemory("alice", "merge", withNew);
            assertThat(merged.added()).isEqualTo(1);
            assertThat(merged.skipped()).isEqualTo(1);
            assertThat(memory.facts("alice")).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder("喜欢简洁", "用的是 Java 21", "新增的记忆");

            var replaced = memory.importMemory("alice", "replace", withNew);
            assertThat(replaced.added()).isEqualTo(2);
            assertThat(memory.facts("alice")).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder(file.facts().get(0).text(), "新增的记忆");
        });
    }

    /** The same version 1 file moves between user, company and agent memory in either direction. */
    @Test
    void exportsAndImportsInteroperateWithCompanyAndAgentMemory() {
        TenantContext.run("acme", () -> {
            var company = new CompanyMemoryService(store, store, store,
                    org.mockito.Mockito.mock(com.superagent.core.agent.AgentStore.class),
                    org.mockito.Mockito.mock(com.superagent.core.project.ProjectStore.class));

            memory.add("alice", "用户偏好", "喜欢简洁");
            MemoryPortability.File userFile = memory.exportMemory("alice");
            assertThat(userFile.source().scope()).isEqualTo("USER");
            var intoCompany = company.importMemory("admin", "merge", userFile);
            assertThat(intoCompany.added()).isEqualTo(1);
            assertThat(company.facts()).extracting(MemoryFact::text).contains("喜欢简洁");

            company.add("admin", "工作约定", "对外报价保留两位小数");
            MemoryPortability.File companyFile = company.exportMemory("admin");
            assertThat(companyFile.source().scope()).isEqualTo("COMPANY");
            var intoUser = memory.importMemory("bob", "merge", companyFile);
            assertThat(intoUser.added()).isEqualTo(2);
            assertThat(memory.facts("bob")).extracting(MemoryFact::text)
                    .containsExactlyInAnyOrder("喜欢简洁", "对外报价保留两位小数");

            MemoryPortability.File agentFile = new MemoryPortability.File(MemoryPortability.VERSION, Instant.now(),
                    new MemoryPortability.Source("acme", "AGENT", "a1", "Ada"), List.of(),
                    List.of(new MemoryPortability.Fact("f1", "踩过的坑", "18080 不能随便重启", null, 0.7, false,
                            "alice", null, null, null, null, 0)),
                    null, List.of());
            var fromAgent = memory.importMemory("bob", "merge", agentFile);
            assertThat(fromAgent.added()).isEqualTo(1);
            assertThat(memory.facts("bob")).extracting(MemoryFact::text).contains("18080 不能随便重启");
        });
    }

    @Test
    void importModeValidationIsEnforced() {
        TenantContext.run("acme", () -> {
            var file = new MemoryPortability.File(1, Instant.now(), null, List.of(), List.of(), null, List.of());
            assertThatThrownBy(() -> memory.importMemory("alice", "append", file))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("merge");
            assertThatThrownBy(() -> memory.importMemory("alice", "merge",
                    new MemoryPortability.File(2, Instant.now(), null, List.of(), List.of(), null, List.of())))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("版本不受支持");
        });
    }
}
