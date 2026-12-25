package com.superagent.agent.memory;

import com.superagent.core.memory.MemoryDigest;
import com.superagent.core.memory.MemoryDigestStore;
import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySummary;
import com.superagent.core.memory.MemorySummaryStore;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The memory stores in maps, for tests that need no PostgreSQL. Dropped rows stay with their delete marks. */
final class InMemoryMemory implements MemoryFactStore, MemorySummaryStore, MemoryEventStore, MemoryDigestStore {

    record Mark(String by, String reason, Instant at) {
    }

    final Map<String, MemoryFact> facts = new LinkedHashMap<>();
    final Map<String, MemorySummary> summaries = new HashMap<>();
    final Map<String, Mark> summaryMarks = new HashMap<>();
    final List<MemoryEvent> events = new ArrayList<>();
    final Map<String, MemoryDigest> digests = new LinkedHashMap<>();
    final Map<String, Mark> digestMarks = new HashMap<>();

    @Override
    public Optional<MemoryFact> find(String id) {
        return Optional.ofNullable(facts.get(id)).filter(f -> !f.deleted());
    }

    @Override
    public List<MemoryFact> list(MemoryScope scope, String scopeId, boolean activeOnly) {
        return facts.values().stream()
                .filter(f -> !f.deleted() && f.scope() == scope && f.scopeId().equals(scopeId))
                .filter(f -> !activeOnly || f.status() == MemoryFact.Status.ACTIVE)
                .sorted(Comparator.comparing(MemoryFact::updatedAt).reversed())
                .toList();
    }

    @Override
    public List<MemoryFact> listAll(MemoryScope scope, int limit) {
        return facts.values().stream().filter(f -> !f.deleted() && f.scope() == scope
                        && f.status() == MemoryFact.Status.ACTIVE)
                .sorted(Comparator.comparing(MemoryFact::updatedAt).reversed()).limit(limit).toList();
    }

    @Override
    public MemoryFact save(MemoryFact fact) {
        facts.put(fact.id(), fact);
        return fact;
    }

    @Override
    public void softDelete(String id, String by, String reason, Instant at) {
        MemoryFact f = facts.get(id);
        if (f != null && !f.deleted()) {
            facts.put(id, f.withDeleted(by, reason, at));
        }
    }

    @Override
    public int countActive(MemoryScope scope, String scopeId) {
        return (int) facts.values().stream()
                .filter(f -> !f.deleted() && f.scope() == scope && f.scopeId().equals(scopeId))
                .filter(f -> f.status() == MemoryFact.Status.ACTIVE).count();
    }

    @Override
    public List<MemoryFact> search(MemoryScope scope, String scopeId, String query, int limit) {
        return list(scope, scopeId, true).stream().filter(f -> f.text().contains(query)).limit(limit).toList();
    }

    @Override
    public List<MemoryFact> stale(MemoryScope scope, Instant before, int limit) {
        return facts.values().stream()
                .filter(f -> !f.deleted() && f.scope() == scope && f.updatedAt().isBefore(before))
                .sorted(Comparator.comparing(MemoryFact::updatedAt)).limit(limit).toList();
    }

    @Override
    public List<MemoryFact> inactiveBefore(Instant before, int limit) {
        return facts.values().stream()
                .filter(f -> !f.deleted() && f.status() != MemoryFact.Status.ACTIVE && f.updatedAt().isBefore(before))
                .sorted(Comparator.comparing(MemoryFact::updatedAt)).limit(limit).toList();
    }

    @Override
    public void used(String id, Instant at) {
        MemoryFact f = facts.get(id);
        if (f != null && !f.deleted()) {
            facts.put(id, new MemoryFact(f.id(), f.scope(), f.scopeId(), f.category(), f.text(), f.status(),
                    f.sourceRef(), f.confidence(), f.pinned(), f.createdBy(), f.updatedBy(), f.createdAt(),
                    f.updatedAt(), at, f.useCount() + 1, f.visibility(), f.visibleTo(),
                    f.deletedAt(), f.deletedBy(), f.deleteReason()));
        }
    }

    @Override
    public List<MemoryFact> listIncludingDeleted(MemoryScope scope, String scopeId) {
        return facts.values().stream()
                .filter(f -> f.scope() == scope && f.scopeId().equals(scopeId))
                .sorted(Comparator.comparing(MemoryFact::updatedAt).reversed())
                .toList();
    }

    @Override
    public Optional<MemorySummary> find(MemoryScope scope, String scopeId) {
        String key = key(scope, scopeId);
        return summaryMarks.containsKey(key) ? Optional.empty() : Optional.ofNullable(summaries.get(key));
    }

    @Override
    public MemorySummary save(MemorySummary summary) {
        String key = key(summary.scope(), summary.scopeId());
        summaryMarks.remove(key);
        summaries.put(key, summary);
        return summary;
    }

    @Override
    public void softDelete(MemoryScope scope, String scopeId, String by, String reason, Instant at) {
        String key = key(scope, scopeId);
        if (summaries.containsKey(key)) {
            summaryMarks.putIfAbsent(key, new Mark(by, reason, at));
        }
    }

    @Override
    public void append(MemoryEvent event) {
        events.add(event);
    }

    @Override
    public List<MemoryEvent> recent(MemoryScope scope, String scopeId, int limit) {
        return events.stream().filter(e -> e.scope() == scope && e.scopeId().equals(scopeId))
                .sorted(Comparator.comparing(MemoryEvent::createdAt).reversed()).limit(limit).toList();
    }

    @Override
    public MemoryDigest save(MemoryDigest digest) {
        digestMarks.remove(digest.id());
        digests.put(digest.id(), digest);
        return digest;
    }

    @Override
    public List<MemoryDigest> list(MemoryScope scope, String scopeId, int limit) {
        return digests.values().stream()
                .filter(d -> !digestMarks.containsKey(d.id()) && d.scope() == scope && d.scopeId().equals(scopeId))
                .sorted(Comparator.comparing(MemoryDigest::toAt).reversed()
                        .thenComparing(Comparator.comparing(MemoryDigest::createdAt).reversed()))
                .limit(limit).toList();
    }

    @Override
    public List<MemoryDigest> pendingMerge(MemoryScope scope, String scopeId) {
        return digests.values().stream()
                .filter(d -> !digestMarks.containsKey(d.id())
                        && d.scope() == scope && d.scopeId().equals(scopeId)
                        && d.status() == MemoryDigest.Status.PENDING_MERGE)
                .sorted(Comparator.comparing(MemoryDigest::fromAt)
                        .thenComparing(MemoryDigest::createdAt)).toList();
    }

    @Override
    public void markProduced(MemoryScope scope, String scopeId, List<String> ids) {
        for (String id : ids) {
            MemoryDigest d = digests.get(id);
            if (d != null && !digestMarks.containsKey(id) && d.scope() == scope && d.scopeId().equals(scopeId)) {
                digests.put(id, d.withStatus(MemoryDigest.Status.PRODUCED));
            }
        }
    }

    @Override
    public void softDeleteAll(MemoryScope scope, String scopeId, String by, String reason, Instant at) {
        for (MemoryDigest d : digests.values()) {
            if (d.scope() == scope && d.scopeId().equals(scopeId)) {
                digestMarks.putIfAbsent(d.id(), new Mark(by, reason, at));
            }
        }
    }

    private static String key(MemoryScope scope, String scopeId) {
        return scope + ":" + scopeId;
    }
}
