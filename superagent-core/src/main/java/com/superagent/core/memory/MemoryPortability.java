package com.superagent.core.memory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Moving memory between companies: the versioned JSON file an export writes and the rules every import follows.
 * Pure logic — the services read and write the stores. Both the agent and the company level share these rules, so a
 * file exported from either imports into either.
 */
public final class MemoryPortability {

    public static final int VERSION = 1;
    static final String OTHER = "其他";

    private MemoryPortability() {
    }

    public record File(Integer version, Instant exportedAt, Source source, List<Digest> digests, List<Fact> facts,
                       String summary, List<Event> events) {
    }

    /** Where the file came from: the company, the scope (AGENT / COMPANY) and the object it belonged to. */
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

    /** What an import did: facts written, existing ones updated, duplicates and already-known facts skipped. */
    public record Import(int added, int updated, int skipped, List<String> unresolvedRefs) {
    }

    /**
     * Rejects the whole file before anything is written: a wrong version or a malformed fact is one clear error, and
     * the target memory is left exactly as it was.
     */
    public static void validate(File file) {
        if (file == null) {
            throw new IllegalArgumentException("记忆文件是空的，无法导入");
        }
        if (file.version() == null || file.version() != VERSION) {
            throw new IllegalArgumentException("记忆文件版本不受支持（" + file.version() + "），当前只支持版本 " + VERSION);
        }
        if (file.facts() == null) {
            throw new IllegalArgumentException("记忆文件缺少 facts，无法导入");
        }
        for (Fact f : file.facts()) {
            if (f == null) {
                throw new IllegalArgumentException("记忆文件里有一条记忆是空的");
            }
            String text = f.text() == null ? "" : f.text().strip();
            if (text.isEmpty()) {
                throw new IllegalArgumentException("记忆文件里有一条空的记忆");
            }
            if (text.length() > MemoryFact.MAX_TEXT) {
                throw new IllegalArgumentException("记忆文件里有一条记忆超过 " + MemoryFact.MAX_TEXT + " 字");
            }
            String category = f.category() == null ? "" : f.category().strip();
            if (category.length() > MemoryFact.MAX_CATEGORY) {
                throw new IllegalArgumentException("记忆文件里有一条记忆的类别超过 " + MemoryFact.MAX_CATEGORY + " 个字");
            }
        }
        if (file.digests() != null) {
            for (Digest d : file.digests()) {
                if (d == null || d.digestText() == null || d.digestText().isBlank()) {
                    throw new IllegalArgumentException("记忆文件里有一条提炼记录是空的");
                }
            }
        }
    }

    /** The facts actually imported: duplicates within one file collapse, and a person-written copy wins. */
    public static List<Fact> incoming(File file) {
        Map<String, Fact> byText = new LinkedHashMap<>();
        for (Fact f : file.facts()) {
            String key = normalize(f.text());
            Fact seen = byText.get(key);
            if (seen == null || (f.pinned() && !seen.pinned())) {
                byText.put(key, f);
            }
        }
        return List.copyOf(byText.values());
    }

    public static MemoryFact toFact(Fact f, MemoryScope scope, String scopeId, String id, Instant now) {
        String category = f.category() == null || f.category().isBlank() ? OTHER : f.category().strip();
        return new MemoryFact(id, scope, scopeId, category, f.text().strip(), MemoryFact.Status.ACTIVE,
                blankToNull(f.sourceRef()), Math.max(0, Math.min(1, f.confidence())), f.pinned(),
                f.createdBy() == null || f.createdBy().isBlank() ? "import" : f.createdBy(), f.updatedBy(),
                f.createdAt() == null ? now : f.createdAt(), f.updatedAt() == null ? now : f.updatedAt(),
                f.lastUsedAt(), Math.max(0, f.useCount()));
    }

    public static MemoryDigest toDigest(Digest d, MemoryScope scope, String scopeId, String id, Instant now) {
        return new MemoryDigest(id, scope, scopeId, d.fromAt() == null ? now : d.fromAt(),
                d.toAt() == null ? now : d.toAt(), blankToNull(d.fromMessageId()), blankToNull(d.toMessageId()),
                Math.max(0, d.messageCount()), d.digestText(),
                "PENDING_MERGE".equalsIgnoreCase(d.status())
                        ? MemoryDigest.Status.PENDING_MERGE : MemoryDigest.Status.PRODUCED,
                d.createdAt() == null ? now : d.createdAt());
    }

    /**
     * The chat / task provenance an imported fact points at that the target company does not have. The fact is still
     * imported; the result carries these refs so the reader knows the source is not visible here.
     */
    public static List<String> unresolvedRefs(List<Fact> facts, Predicate<String> exists) {
        LinkedHashSet<String> refs = new LinkedHashSet<>();
        for (Fact f : facts) {
            String ref = f.sourceRef();
            if (ref == null || ref.isBlank()) {
                continue;
            }
            if ((ref.startsWith("chat:") || ref.startsWith("task:")) && !exists.test(ref)) {
                refs.add(ref);
            }
        }
        return new ArrayList<>(refs);
    }

    /** The text without spacing or punctuation, lowercased: the same fact written twice lands on one key. */
    public static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}\\u3000-\\u303F\\uFF01-\\uFF65]+", "");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
