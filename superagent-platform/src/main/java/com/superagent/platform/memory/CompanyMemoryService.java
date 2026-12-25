package com.superagent.platform.memory;

import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemoryPortability;
import com.superagent.core.memory.MemoryRanker;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySummary;
import com.superagent.core.memory.MemorySummaryStore;
import com.superagent.core.project.Project;
import com.superagent.core.project.ProjectStore;
import com.superagent.core.task.TaskStore;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The company's shared memory: conventions, terms and standing decisions every agent of the company should know.
 * Administrators curate it (one line per fact); the summary is rendered from those facts and prepended to every new
 * agent session, so an agent starts knowing the company without searching. Every member may read it; no model writes
 * here — it is a company policy store, not something distilled from conversations.
 */
@Service
public class CompanyMemoryService {

    static final int MAX_FACTS = 500;
    private static final String OTHER = "其他";

    /** How many active facts of each scope an insights pass reads; enough for a company, bounded for a page load. */
    static final int AGENT_SCAN = 5_000;
    static final int PROJECT_SCAN = 2_000;
    static final int MAX_INSIGHTS = 20;

    private final MemoryFactStore facts;
    private final MemorySummaryStore summaries;
    private final MemoryEventStore events;
    private final AgentStore agents;
    private final ProjectStore projects;
    private final CompanyMemoryPermissions access;
    private ChatStore chats;
    private TaskStore tasks;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setChats(ChatStore chats) {
        this.chats = chats;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTasks(TaskStore tasks) {
        this.tasks = tasks;
    }

    public CompanyMemoryService(MemoryFactStore facts, MemorySummaryStore summaries, MemoryEventStore events,
                                AgentStore agents, ProjectStore projects) {
        this(facts, summaries, events, agents, projects, new CompanyMemoryPermissions());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CompanyMemoryService(MemoryFactStore facts, MemorySummaryStore summaries, MemoryEventStore events,
                                AgentStore agents, ProjectStore projects, CompanyMemoryPermissions access) {
        this.facts = facts;
        this.summaries = summaries;
        this.events = events;
        this.agents = agents;
        this.projects = projects;
        this.access = access;
    }

    /** Whether {@code user} may read the company's memory (its summary and facts). */
    public boolean canRead(String user) {
        return access.permits(user, CompanyMemoryPermissions.READ);
    }

    private void requireWrite(String user) {
        if (!access.permits(user, CompanyMemoryPermissions.WRITE)) {
            throw new ForbiddenException("公司的权限设置不允许你修改公司记忆");
        }
    }

    private static String company() {
        return TenantContext.require();
    }

    /** What every new agent session carries; null when the company hasn't written anything. */
    public String summary() {
        return summaries.find(MemoryScope.COMPANY, company()).map(MemorySummary::text)
                .filter(s -> !s.isBlank()).orElse(null);
    }

    public Instant updatedAt() {
        return summaries.find(MemoryScope.COMPANY, company()).map(MemorySummary::updatedAt).orElse(null);
    }

    public List<MemoryFact> facts() {
        return facts.list(MemoryScope.COMPANY, company(), true);
    }

    /** An administrator adds a fact; the summary follows immediately. */
    public MemoryFact add(String by, String category, String text) {
        requireWrite(by);
        String cat = category(category);
        String body = text(text);
        synchronized (this) {
            if (facts.countActive(MemoryScope.COMPANY, company()) >= MAX_FACTS) {
                throw new IllegalStateException("公司记忆已满（" + MAX_FACTS + " 条），请先删掉一些");
            }
            Instant now = Instant.now();
            MemoryFact fact = new MemoryFact(UUID.randomUUID().toString(), MemoryScope.COMPANY, company(), cat, body,
                    MemoryFact.Status.ACTIVE, null, 1.0, true, by, null, now, now, null, 0);
            save(fact, MemoryEvent.Action.ADD, null, by);
            regenerateSummary();
            return fact;
        }
    }

    public MemoryFact update(String by, String id, String category, String text) {
        requireWrite(by);
        MemoryFact now = fact(id);
        Instant at = Instant.now();
        MemoryFact next = now.withText(category(category), text(text), by, at).withPinned(true, by, at);
        synchronized (this) {
            save(next, MemoryEvent.Action.UPDATE, now.text(), by);
            regenerateSummary();
            return next;
        }
    }

    public void delete(String by, String id) {
        requireWrite(by);
        MemoryFact now = fact(id);
        Instant at = Instant.now();
        synchronized (this) {
            save(now.withStatus(MemoryFact.Status.DELETED, by, at).withDeleted(by, "user deleted", at),
                    MemoryEvent.Action.DELETE, now.text(), by);
            regenerateSummary();
        }
    }

    /** The versioned file a company's memory exports to: facts and summary, no raw conversations. */
    public MemoryPortability.File exportMemory(String user) {
        requireWrite(user);
        String tenant = company();
        List<MemoryPortability.Fact> exported = facts().stream()
                .map(f -> new MemoryPortability.Fact(f.id(), f.category(), f.text(), f.sourceRef(), f.confidence(),
                        f.pinned(), f.createdBy(), f.updatedBy(), f.createdAt(), f.updatedAt(), f.lastUsedAt(),
                        f.useCount()))
                .toList();
        return new MemoryPortability.File(MemoryPortability.VERSION, Instant.now(),
                new MemoryPortability.Source(tenant, MemoryScope.COMPANY.name(), tenant, null),
                List.of(), exported, summary(), List.of());
    }

    /**
     * Imports a validated file into company memory: merge dedupes by text (a person-written fact wins), replace
     * clears the company's facts and summary first. Facts get fresh ids and belong to the target company; the source
     * company is never touched. L1 digests don't apply at company level and are ignored.
     */
    public MemoryPortability.Import importMemory(String user, String mode, MemoryPortability.File file) {
        requireWrite(user);
        String how = mode == null || mode.isBlank() ? "merge" : mode.strip().toLowerCase(Locale.ROOT);
        if (!how.equals("merge") && !how.equals("replace")) {
            throw new IllegalArgumentException("导入模式只能是 merge（合并）或 replace（覆盖）");
        }
        MemoryPortability.validate(file);
        List<MemoryPortability.Fact> incoming = MemoryPortability.incoming(file);
        String tenant = company();
        int added = 0;
        int updated = 0;
        List<MemoryPortability.Fact> written = new ArrayList<>();
        synchronized (this) {
            Instant now = Instant.now();
            if (how.equals("replace")) {
                for (MemoryFact f : facts.list(MemoryScope.COMPANY, tenant, false)) {
                    facts.softDelete(f.id(), user, "import replace", now);
                }
                summaries.softDelete(MemoryScope.COMPANY, tenant, user, "import replace", now);
                for (MemoryPortability.Fact f : incoming) {
                    MemoryFact fact = MemoryPortability.toFact(f, MemoryScope.COMPANY, tenant,
                            UUID.randomUUID().toString(), now);
                    save(fact, MemoryEvent.Action.ADD, null, user, "import");
                    written.add(f);
                    added++;
                }
            } else {
                Map<String, MemoryFact> existing = new HashMap<>();
                for (MemoryFact f : facts()) {
                    existing.putIfAbsent(MemoryPortability.normalize(f.text()), f);
                }
                for (MemoryPortability.Fact f : incoming) {
                    String key = MemoryPortability.normalize(f.text());
                    MemoryFact seen = existing.get(key);
                    if (seen == null) {
                        MemoryFact fact = MemoryPortability.toFact(f, MemoryScope.COMPANY, tenant,
                                UUID.randomUUID().toString(), now);
                        save(fact, MemoryEvent.Action.ADD, null, user, "import");
                        existing.put(key, fact);
                        written.add(f);
                        added++;
                    } else if (f.pinned() && !seen.pinned()) {
                        MemoryFact next = MemoryPortability.toFact(f, MemoryScope.COMPANY, tenant, seen.id(), now);
                        save(next, MemoryEvent.Action.UPDATE, seen.text(), user, "import");
                        existing.put(key, next);
                        written.add(f);
                        updated++;
                    }
                }
            }
            regenerateSummary();
        }
        List<String> unresolved = MemoryPortability.unresolvedRefs(written, this::sourceExists);
        return new MemoryPortability.Import(added, updated, file.facts().size() - added - updated, unresolved);
    }

    private boolean sourceExists(String ref) {
        if (ref.startsWith("chat:")) {
            String id = ref.substring("chat:".length());
            return chats != null && !id.isBlank() && chats.findSession(id).isPresent();
        }
        if (ref.startsWith("task:")) {
            String id = ref.substring("task:".length());
            return tasks != null && !id.isBlank() && tasks.findTask(id).isPresent();
        }
        return true;
    }

    /** One theme several agents or projects learned on their own; promoting it makes it company policy. */
    public record Insight(String text, String category, List<Source> sources) {

        public record Source(String kind, String id, String name) {
        }
    }

    /**
     * What several agents or projects wrote independently (the same fact, ignoring spacing and punctuation) and the
     * company hasn't adopted yet: a hint that it belongs in company memory. Deterministic: no model, no cost.
     */
    public List<Insight> insights() {
        Set<String> known = new LinkedHashSet<>();
        factStoreActive().forEach(f -> known.add(normalize(f.text())));
        Map<String, Group> groups = new LinkedHashMap<>();
        collect(groups, facts.listAll(MemoryScope.AGENT, AGENT_SCAN), "agent", known);
        collect(groups, facts.listAll(MemoryScope.PROJECT, PROJECT_SCAN), "project", known);
        return groups.values().stream().filter(g -> g.scopes.size() >= 2)
                .sorted((a, b) -> a.scopes.size() != b.scopes.size()
                        ? Integer.compare(b.scopes.size(), a.scopes.size())
                        : b.latest.compareTo(a.latest))
                .limit(MAX_INSIGHTS)
                .map(this::insight)
                .toList();
    }

    /** Adopts one insight into company memory (the candidate is looked up again, so only a real one is promoted). */
    public MemoryFact promote(String by, String text) {
        Insight candidate = insights().stream().filter(i -> i.text().equals(text)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("这条洞察已经不在列表里了"));
        MemoryFact fact = add(by, candidate.category(), candidate.text());
        events.append(new MemoryEvent(UUID.randomUUID().toString(), MemoryScope.COMPANY, company(), fact.id(),
                MemoryEvent.Action.PROMOTE, null, fact.text(), by,
                "promoted from " + candidate.sources().size() + " agents/projects", Instant.now()));
        return fact;
    }

    private List<MemoryFact> factStoreActive() {
        return facts.list(MemoryScope.COMPANY, company(), true);
    }

    private void collect(Map<String, Group> groups, List<MemoryFact> scopeFacts, String kind, Set<String> known) {
        for (MemoryFact f : scopeFacts) {
            String key = normalize(f.text());
            if (key.isEmpty() || known.contains(key)) {
                continue; // already company policy, or nothing to compare
            }
            Group g = groups.computeIfAbsent(key, k -> new Group(f.text(), f.updatedAt()));
            if (!g.scopes.add(f.scope() + ":" + f.scopeId())) {
                continue; // this agent / project already said it
            }
            g.sources.add(new Insight.Source(kind, f.scopeId(), name(kind, f.scopeId())));
            g.categories.merge(f.category(), 1, Integer::sum);
            if (f.updatedAt().isAfter(g.latest)) {
                g.latest = f.updatedAt();
            }
        }
    }

    private String name(String kind, String id) {
        if (kind.equals("agent")) {
            return agents.find(id).map(Agent::name).orElse(id);
        }
        return projects.find(id).map(Project::name).orElse(id);
    }

    private Insight insight(Group g) {
        String category = g.categories.entrySet().stream()
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("其他");
        return new Insight(g.text, category, List.copyOf(g.sources));
    }

    private static final class Group {
        final String text;
        final Set<String> scopes = new LinkedHashSet<>();
        final List<Insight.Source> sources = new ArrayList<>();
        final Map<String, Integer> categories = new LinkedHashMap<>();
        Instant latest;

        Group(String text, Instant latest) {
            this.text = text;
            this.latest = latest;
        }
    }

    /** The text without spacing or punctuation, lowercased: two agents writing the same fact normally land together. */
    static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}\\u3000-\\u303F\\uFF01-\\uFF65]+", "");
    }

    private MemoryFact fact(String id) {
        // Bound to this company twice over: the store already filters by company_id (and RLS enforces it), and the
        // scope id must be ours, so an id from anywhere else can never be edited or deleted through here.
        String tenant = company();
        return facts.find(id)
                .filter(f -> f.scope() == MemoryScope.COMPANY && tenant.equals(f.scopeId())
                        && f.status() != MemoryFact.Status.DELETED)
                .orElseThrow(() -> new NotFoundException("公司记忆里没有这一条"));
    }

    private void save(MemoryFact fact, MemoryEvent.Action action, String before, String actor) {
        save(fact, action, before, actor, null);
    }

    private void save(MemoryFact fact, MemoryEvent.Action action, String before, String actor, String reason) {
        facts.save(fact);
        events.append(new MemoryEvent(UUID.randomUUID().toString(), MemoryScope.COMPANY, company(), fact.id(), action,
                before, fact.text(), actor, reason, Instant.now()));
    }

    /** The summary always follows the facts: rendered again after every change, gone when none is left. */
    private void regenerateSummary() {
        List<MemoryFact> active = facts.list(MemoryScope.COMPANY, company(), true);
        if (active.isEmpty()) {
            summaries.softDelete(MemoryScope.COMPANY, company(), "system", "summary empty (no active facts)",
                    Instant.now());
            return;
        }
        summaries.save(new MemorySummary(MemoryScope.COMPANY, company(),
                MemoryRanker.render("公司记忆", active), Instant.now()));
    }

    private static String category(String raw) {
        String c = raw == null ? "" : raw.strip().replaceAll("^#+\\s*", "").replaceAll("\\s*\\n\\s*", " ");
        if (c.isEmpty()) {
            return OTHER;
        }
        if (c.length() > MemoryFact.MAX_CATEGORY) {
            throw new IllegalArgumentException("类别名最多 " + MemoryFact.MAX_CATEGORY + " 个字");
        }
        return c;
    }

    private static String text(String raw) {
        String body = raw == null ? "" : raw.strip();
        if (body.isEmpty()) {
            throw new IllegalArgumentException("请填写要记下的内容");
        }
        if (body.length() > MemoryFact.MAX_TEXT) {
            throw new IllegalArgumentException("一条公司记忆最多 " + MemoryFact.MAX_TEXT + " 字");
        }
        return body;
    }
}
