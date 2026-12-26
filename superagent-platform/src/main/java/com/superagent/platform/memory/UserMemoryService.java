package com.superagent.platform.memory;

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
import com.superagent.core.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * A user's personal memory: facts only they (or their SuperAgent) write; any agent assigned to them may read.
 * Scoped by user id and company: two users in the same company each have an isolated store.
 */
@Service
public class UserMemoryService {

    static final int MAX_FACTS = 500;
    private static final String OTHER = "其他";

    private final MemoryFactStore facts;
    private final MemorySummaryStore summaries;
    private final MemoryEventStore events;

    public UserMemoryService(MemoryFactStore facts, MemorySummaryStore summaries, MemoryEventStore events) {
        this.facts = facts;
        this.summaries = summaries;
        this.events = events;
    }

    /** The user's personal facts, active only. */
    public List<MemoryFact> facts(String userId) {
        return facts.list(MemoryScope.USER, userId, true);
    }

    /** The rendered summary injected at the start of a session; null when the user has written nothing. */
    public String summary(String userId) {
        return summaries.find(MemoryScope.USER, userId).map(MemorySummary::text)
                .filter(s -> !s.isBlank()).orElse(null);
    }

    public Instant updatedAt(String userId) {
        return summaries.find(MemoryScope.USER, userId).map(MemorySummary::updatedAt).orElse(null);
    }

    public MemoryFact add(String userId, String category, String text) {
        return add(userId, category, text, null);
    }

    public MemoryFact add(String userId, String category, String text, String sourceRef) {
        String cat = category(category);
        String body = text(text);
        synchronized (lockFor(userId)) {
            if (facts.countActive(MemoryScope.USER, userId) >= MAX_FACTS) {
                throw new IllegalStateException("个人记忆已满（" + MAX_FACTS + " 条），请先删掉一些");
            }
            Instant now = Instant.now();
            MemoryFact fact = new MemoryFact(UUID.randomUUID().toString(), MemoryScope.USER, userId, cat, body,
                    MemoryFact.Status.ACTIVE, sourceRef, 1.0, true, userId, null, now, now, null, 0);
            save(fact, MemoryEvent.Action.ADD, null, userId);
            regenerateSummary(userId);
            return fact;
        }
    }

    public MemoryFact update(String userId, String factId, String category, String text) {
        MemoryFact now = fact(userId, factId);
        Instant at = Instant.now();
        MemoryFact next = now.withText(category(category), text(text), userId, at).withPinned(true, userId, at);
        synchronized (lockFor(userId)) {
            save(next, MemoryEvent.Action.UPDATE, now.text(), userId);
            regenerateSummary(userId);
            return next;
        }
    }

    public void delete(String userId, String factId) {
        MemoryFact now = fact(userId, factId);
        Instant at = Instant.now();
        synchronized (lockFor(userId)) {
            save(now.withStatus(MemoryFact.Status.DELETED, userId, at).withDeleted(userId, "user deleted", at),
                    MemoryEvent.Action.DELETE, now.text(), userId);
            regenerateSummary(userId);
        }
    }

    public MemoryPortability.File exportMemory(String userId) {
        List<MemoryPortability.Fact> exported = facts(userId).stream()
                .map(f -> new MemoryPortability.Fact(f.id(), f.category(), f.text(), f.sourceRef(), f.confidence(),
                        f.pinned(), f.createdBy(), f.updatedBy(), f.createdAt(), f.updatedAt(), f.lastUsedAt(),
                        f.useCount()))
                .toList();
        String companyId = TenantContext.current().orElse(null);
        return new MemoryPortability.File(MemoryPortability.VERSION, Instant.now(),
                new MemoryPortability.Source(companyId, MemoryScope.USER.name(), userId, null),
                List.of(), exported, summary(userId), List.of());
    }

    public MemoryPortability.Import importMemory(String userId, String mode, MemoryPortability.File file) {
        String how = mode == null || mode.isBlank() ? "merge" : mode.strip().toLowerCase(Locale.ROOT);
        if (!how.equals("merge") && !how.equals("replace")) {
            throw new IllegalArgumentException("导入模式只能是 merge（合并）或 replace（覆盖）");
        }
        MemoryPortability.validate(file);
        List<MemoryPortability.Fact> incoming = MemoryPortability.incoming(file);
        int added = 0;
        int updated = 0;
        List<MemoryPortability.Fact> written = new ArrayList<>();
        synchronized (lockFor(userId)) {
            Instant now = Instant.now();
            if (how.equals("replace")) {
                for (MemoryFact f : facts.list(MemoryScope.USER, userId, false)) {
                    facts.softDelete(f.id(), userId, "import replace", now);
                }
                summaries.softDelete(MemoryScope.USER, userId, userId, "import replace", now);
                for (MemoryPortability.Fact f : incoming) {
                    MemoryFact fact = MemoryPortability.toFact(f, MemoryScope.USER, userId,
                            UUID.randomUUID().toString(), now);
                    save(fact, MemoryEvent.Action.ADD, null, userId, "import");
                    written.add(f);
                    added++;
                }
            } else {
                Map<String, MemoryFact> existing = new HashMap<>();
                for (MemoryFact f : facts(userId)) {
                    existing.putIfAbsent(MemoryPortability.normalize(f.text()), f);
                }
                for (MemoryPortability.Fact f : incoming) {
                    String key = MemoryPortability.normalize(f.text());
                    MemoryFact seen = existing.get(key);
                    if (seen == null) {
                        MemoryFact fact = MemoryPortability.toFact(f, MemoryScope.USER, userId,
                                UUID.randomUUID().toString(), now);
                        save(fact, MemoryEvent.Action.ADD, null, userId, "import");
                        existing.put(key, fact);
                        written.add(f);
                        added++;
                    } else if (f.pinned() && !seen.pinned()) {
                        MemoryFact next = MemoryPortability.toFact(f, MemoryScope.USER, userId, seen.id(), now);
                        save(next, MemoryEvent.Action.UPDATE, seen.text(), userId, "import");
                        existing.put(key, next);
                        written.add(f);
                        updated++;
                    }
                }
            }
            regenerateSummary(userId);
        }
        return new MemoryPortability.Import(added, updated, file.facts().size() - added - updated, List.of());
    }

    /** The fact if it is active and belongs to this user; NotFoundException otherwise. */
    private MemoryFact fact(String userId, String id) {
        return facts.find(id)
                .filter(f -> f.scope() == MemoryScope.USER && userId.equals(f.scopeId())
                        && f.status() != MemoryFact.Status.DELETED)
                .orElseThrow(() -> new NotFoundException("个人记忆里没有这一条"));
    }

    private void save(MemoryFact fact, MemoryEvent.Action action, String before, String actor) {
        save(fact, action, before, actor, null);
    }

    private void save(MemoryFact fact, MemoryEvent.Action action, String before, String actor, String reason) {
        facts.save(fact);
        String companyId = TenantContext.current().orElse(null);
        events.append(new MemoryEvent(UUID.randomUUID().toString(), MemoryScope.USER, fact.scopeId(), fact.id(), action,
                before, fact.text(), actor, reason, Instant.now()));
    }

    private void regenerateSummary(String userId) {
        List<MemoryFact> active = facts.list(MemoryScope.USER, userId, true);
        if (active.isEmpty()) {
            summaries.softDelete(MemoryScope.USER, userId, "system", "summary empty (no active facts)", Instant.now());
            return;
        }
        summaries.save(new MemorySummary(MemoryScope.USER, userId,
                MemoryRanker.render("人的记忆", active), Instant.now()));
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
            throw new IllegalArgumentException("一条个人记忆最多 " + MemoryFact.MAX_TEXT + " 字");
        }
        return body;
    }

    // Per-user locks: synchronised on this service's monitor is too coarse; a small intern pool is enough.
    private final Map<String, Object> locks = new java.util.concurrent.ConcurrentHashMap<>();

    private Object lockFor(String userId) {
        return locks.computeIfAbsent(userId, k -> new Object());
    }
}
