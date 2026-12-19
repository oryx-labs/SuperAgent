package com.superagent.knowledge;

import com.superagent.core.file.FileAccess;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeChunkStore.VectorHit;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Searches the built-in base's local index, scoped to what the caller may see. With an embedding model configured the
 * text matches and the nearest vectors are combined by reciprocal rank (each list's k-th result scores 1/(60+k)): a
 * chunk found by both ranks above one found by either alone. Without one, text only.
 */
@Component
public class BuiltinKnowledgeSearcher {

    private static final Logger log = LoggerFactory.getLogger(BuiltinKnowledgeSearcher.class);
    /** The usual RRF constant: large enough that ranks 1 and 2 aren't far apart. */
    static final int RRF_K = 60;

    private final KnowledgeChunkStore chunks;
    private final KnowledgeEmbeddingService embeddings;
    private final UsageRecorder usage;
    private KnowledgeSearchSettings settings; // optional: null in tests uses the defaults
    private FileAccess files; // required for file hits: null denies them (fail closed), never trusts the index alone

    public BuiltinKnowledgeSearcher(KnowledgeChunkStore chunks, KnowledgeEmbeddingService embeddings) {
        this(chunks, embeddings, null);
    }

    @Autowired
    public BuiltinKnowledgeSearcher(KnowledgeChunkStore chunks, KnowledgeEmbeddingService embeddings,
                                    UsageRecorder usage) {
        this.chunks = chunks;
        this.embeddings = embeddings;
        this.usage = usage;
    }

    @Autowired(required = false)
    void setSearchSettings(KnowledgeSearchSettings settings) {
        this.settings = settings;
    }

    @Autowired(required = false)
    void setFileAccess(FileAccess files) {
        this.files = files;
    }

    public List<KnowledgeHit> search(KnowledgeSearchQuery query) {
        KnowledgeSearchSettings.Settings limits = settings == null ? KnowledgeSearchSettings.DEFAULTS : settings.current();
        int perBase = Math.min(50, Math.max(query.limit() * 3, query.limit()));
        List<KnowledgeChunk> text = chunks.search(query.query(), query.owner(), query.agentId(), query.projectId(),
                perBase).stream().filter(c -> visible(c, query)).toList();
        int snippetChars = limits.snippetChars();
        // Keyword first: when text alone fills what was asked for, the query embedding is not worth paying for.
        if (KnowledgeSearchSettings.OFF.equals(limits.vectorMode())
                || KnowledgeSearchSettings.AUTO.equals(limits.vectorMode()) && text.size() >= query.limit()) {
            return text.stream().limit(query.limit()).map(c -> hit(c, query.query(), 1.0, snippetChars)).toList();
        }
        List<VectorHit> vector = nearest(query, perBase).stream().filter(v -> visible(v.chunk(), query)).toList();
        if (vector.isEmpty()) {
            return text.stream().limit(query.limit()).map(c -> hit(c, query.query(), 1.0, snippetChars)).toList();
        }

        Map<String, KnowledgeChunk> found = new LinkedHashMap<>();
        Map<String, Double> scores = new LinkedHashMap<>();
        rankText(text, found, scores);
        rankVectors(vector, found, scores);
        return scores.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                .limit(query.limit())
                .map(e -> hit(found.get(e.getKey()), query.query(), e.getValue(), snippetChars))
                .toList();
    }

    /** The nearest chunks by meaning, or none when there is no embedding model or the call fails (text still answers). */
    private List<VectorHit> nearest(KnowledgeSearchQuery query, int limit) {
        KnowledgeEmbeddingService.Config config = embeddings.config().orElse(null);
        if (config == null || query.query() == null || query.query().isBlank()) {
            return List.of();
        }
        try {
            KnowledgeEmbeddingService.EmbeddingResult embedded = embeddings.embedAll(List.of(query.query()));
            recordQuery(query, config, embedded.tokens());
            if (embedded.vectors().isEmpty()) {
                return List.of();
            }
            float[] target = embedded.vectors().get(0);
            return chunks.searchVector(target, config.model(), target.length, query.owner(), query.agentId(),
                    query.projectId(), limit);
        } catch (RuntimeException e) {
            log.warn("knowledge vector search fell back to text: {}", e.getMessage());
            return List.of();
        }
    }

    /** The search's own embedding, on whoever searched: retrieval is a knowledge-pool cost, not free text matching. */
    private void recordQuery(KnowledgeSearchQuery query, KnowledgeEmbeddingService.Config config, long tokens) {
        if (usage == null || tokens <= 0) {
            return;
        }
        usage.record(new UsageContext(query.owner(), UsageContext.SOURCE_KNOWLEDGE_QUERY, query.agentId(),
                        null, null, null),
                "[{\"model\":\"" + config.model().replace("\\", "\\\\").replace("\"", "\\\"")
                        + "\",\"input\":" + tokens + "}]");
    }

    /** A chunk is the caller's, their agent's or their project's, and only their own memory when asked; a file hit
     * must also be a file the caller may read now, not just when it was indexed. */
    private boolean visible(KnowledgeChunk c, KnowledgeSearchQuery query) {
        if (!query.types().isEmpty() && !query.types().contains(c.sourceType())) {
            return false;
        }
        if (query.ownMemory() && !query.agentId().equals(c.agentId())) {
            return false;
        }
        return !"file".equals(c.sourceType()) || (files != null && files.canRead(c.sourceId(), query.owner()));
    }

    private static void rankText(List<KnowledgeChunk> list, Map<String, KnowledgeChunk> found, Map<String, Double> scores) {
        for (int i = 0; i < list.size(); i++) {
            add(list.get(i), 1.0 / (RRF_K + i + 1), found, scores);
        }
    }

    private static void rankVectors(List<VectorHit> list, Map<String, KnowledgeChunk> found, Map<String, Double> scores) {
        for (int i = 0; i < list.size(); i++) {
            add(list.get(i).chunk(), 1.0 / (RRF_K + i + 1), found, scores);
        }
    }

    private static void add(KnowledgeChunk c, double score, Map<String, KnowledgeChunk> found,
                            Map<String, Double> scores) {
        String key = key(c);
        found.putIfAbsent(key, c);
        scores.merge(key, score, Double::sum);
    }

    static String key(KnowledgeChunk c) {
        return c.sourceType() + ":" + c.sourceId() + "#" + c.seq();
    }

    private static KnowledgeHit hit(KnowledgeChunk c, String query, double score, int snippetChars) {
        return new KnowledgeHit(KnowledgeBase.BUILTIN_ID, "内置", c.sourceType(), key(c), c.title(), c.locator(),
                snippet(c.text(), query, snippetChars), null, c.sourceUpdatedAt(), score, c.sourceId(), List.of());
    }

    /** The hit's surroundings, so the agent sees where the query (its first word to occur) actually is. */
    static String snippet(String text, String query) {
        return snippet(text, query, 300);
    }

    static String snippet(String text, String query, int maxChars) {
        String clean = text == null ? "" : text.strip();
        if (clean.isEmpty()) {
            return "";
        }
        int size = Math.max(1, maxChars);
        String lower = clean.toLowerCase(Locale.ROOT);
        int at = -1;
        for (String word : (query == null ? "" : query.toLowerCase(Locale.ROOT)).split("\\s+")) {
            int i = word.isBlank() ? -1 : lower.indexOf(word);
            if (i >= 0 && (at < 0 || i < at)) {
                at = i;
            }
        }
        int from = at < 0 ? 0 : Math.max(0, at - size / 2);
        int to = Math.min(clean.length(), from + size);
        return (from > 0 ? "…" : "") + clean.substring(from, to) + (to < clean.length() ? "…" : "");
    }
}
