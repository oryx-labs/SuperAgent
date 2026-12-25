package com.superagent.api.memory;

import com.superagent.core.memory.MemoryPortability;

import java.time.Instant;
import java.util.List;

/**
 * The versioned JSON file memory is exported to and imported from (agent or company level), plus what an import
 * did. Field names match {@link MemoryPortability.File}, so a file exported from either level imports into either.
 */
public record MemoryExportDto(Integer version, Instant exportedAt, Source source, List<Digest> digests,
                              List<Fact> facts, String summary, List<Event> events) {

    public record Source(String companyId, String scope, String scopeId, String agentName) {
    }

    public record Digest(String id, Instant fromAt, Instant toAt, String fromMessageId, String toMessageId,
                         int messageCount, String digestText, String status, Instant createdAt) {
    }

    public record Fact(String id, String category, String text, String sourceRef, double confidence, boolean pinned,
                       String createdBy, String updatedBy, Instant createdAt, Instant updatedAt, Instant lastUsedAt,
                       int useCount) {
    }

    public record Event(String id, String factId, String action, String beforeText, String afterText, String actor,
                        String reason, Instant createdAt) {
    }

    /** What an import did: facts written, existing ones updated, input facts skipped, and refs not visible here. */
    public record ImportResult(int added, int updated, int skipped, List<String> unresolvedRefs) {
    }

    public MemoryPortability.File toFile() {
        return new MemoryPortability.File(version, exportedAt,
                source == null ? null : new MemoryPortability.Source(source.companyId(), source.scope(),
                        source.scopeId(), source.agentName()),
                digests == null ? null : digests.stream().map(d -> d == null ? null
                        : new MemoryPortability.Digest(d.id(), d.fromAt(), d.toAt(), d.fromMessageId(),
                                d.toMessageId(), d.messageCount(), d.digestText(), d.status(), d.createdAt())).toList(),
                facts == null ? null : facts.stream().map(f -> f == null ? null
                        : new MemoryPortability.Fact(f.id(), f.category(), f.text(), f.sourceRef(), f.confidence(),
                                f.pinned(), f.createdBy(), f.updatedBy(), f.createdAt(), f.updatedAt(), f.lastUsedAt(),
                                f.useCount())).toList(),
                summary,
                events == null ? null : events.stream().map(e -> e == null ? null
                        : new MemoryPortability.Event(e.id(), e.factId(), e.action(), e.beforeText(), e.afterText(),
                                e.actor(), e.reason(), e.createdAt())).toList());
    }

    public static MemoryExportDto from(MemoryPortability.File file) {
        return new MemoryExportDto(file.version(), file.exportedAt(),
                file.source() == null ? null : new Source(file.source().companyId(), file.source().scope(),
                        file.source().scopeId(), file.source().agentName()),
                file.digests() == null ? null : file.digests().stream()
                        .map(d -> new Digest(d.id(), d.fromAt(), d.toAt(), d.fromMessageId(), d.toMessageId(),
                                d.messageCount(), d.digestText(), d.status(), d.createdAt())).toList(),
                file.facts() == null ? null : file.facts().stream()
                        .map(f -> new Fact(f.id(), f.category(), f.text(), f.sourceRef(), f.confidence(), f.pinned(),
                                f.createdBy(), f.updatedBy(), f.createdAt(), f.updatedAt(), f.lastUsedAt(),
                                f.useCount())).toList(),
                file.summary(),
                file.events() == null ? null : file.events().stream()
                        .map(e -> new Event(e.id(), e.factId(), e.action(), e.beforeText(), e.afterText(), e.actor(),
                                e.reason(), e.createdAt())).toList());
    }

    public static ImportResult from(MemoryPortability.Import result) {
        return new ImportResult(result.added(), result.updated(), result.skipped(), result.unresolvedRefs());
    }
}
