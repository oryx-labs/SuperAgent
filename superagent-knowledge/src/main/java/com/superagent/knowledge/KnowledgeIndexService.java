package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.knowledge.KnowledgeSourceState;
import com.superagent.core.knowledge.KnowledgeSourceStore;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Turns a source's text into chunks in the built-in base. One source is replaced whole, never half old and half new. */
@Service
public class KnowledgeIndexService implements KnowledgeIndex {

    static final int CHUNK = 800;
    static final int OVERLAP = 100;
    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexService.class);
    private final KnowledgeChunkStore chunks;
    private final KnowledgeEmbeddingService embeddings;
    /** Resolved on use: the usage recorder reaches back to the project service, which indexes through here. */
    private final org.springframework.beans.factory.ObjectProvider<UsageRecorder> usage;
    private KnowledgeSearchSettings settings; // optional: vectors off skips the embedding at indexing too
    private KnowledgeSourceStore sources; // optional: no store means states aren't kept
    /**
     * Where vectors are computed. Off the caller's thread in the running server: a model the company runs on CPUs takes
     * about a second per chunk, and an upload must not wait minutes for a long document's vectors.
     */
    private java.util.concurrent.Executor embedder = java.util.concurrent.Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "knowledge-embed");
        thread.setDaemon(true);
        return thread;
    });

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSearchSettings(KnowledgeSearchSettings settings) {
        this.settings = settings;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSources(KnowledgeSourceStore sources) {
        this.sources = sources;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public KnowledgeIndexService(KnowledgeChunkStore chunks, KnowledgeEmbeddingService embeddings,
                                 org.springframework.beans.factory.ObjectProvider<UsageRecorder> usage) {
        this.chunks = chunks;
        this.embeddings = embeddings;
        this.usage = usage;
    }

    /** For callers that already hold the recorder (tests): the same instance is returned every time. */
    public KnowledgeIndexService(KnowledgeChunkStore chunks, KnowledgeEmbeddingService embeddings, UsageRecorder usage) {
        this(chunks, embeddings, of(usage));
        this.embedder = Runnable::run; // a test sees the vectors as soon as the text is indexed
    }

    void setEmbedder(java.util.concurrent.Executor embedder) {
        this.embedder = embedder;
    }

    private static org.springframework.beans.factory.ObjectProvider<UsageRecorder> of(UsageRecorder usage) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override public UsageRecorder getObject() { return usage; }
            @Override public UsageRecorder getObject(Object... args) { return usage; }
            @Override public UsageRecorder getIfAvailable() { return usage; }
            @Override public UsageRecorder getIfUnique() { return usage; }
        };
    }

    @Override
    public void changed(String sourceType, String sourceId, String title, String text, String owner, String agentId,
                        String projectId, Instant sourceUpdatedAt) {
        changed(sourceType, sourceId, title, text, owner, agentId, projectId, sourceUpdatedAt, true);
    }

    @Override
    public void changed(String sourceType, String sourceId, String title, String text, String owner, String agentId,
                        String projectId, Instant sourceUpdatedAt, boolean fromContent) {
        List<KnowledgeChunk> chunksOfSource = chunk(sourceType, sourceId, title, text, owner, agentId, projectId,
                sourceUpdatedAt);
        apply(sourceType, sourceId, chunksOfSource, fromContent);
    }

    private void apply(String sourceType, String sourceId, List<KnowledgeChunk> next, boolean fromContent) {
        if (next.isEmpty()) {
            chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId, next);
            record(sourceType, sourceId, KnowledgeSourceState.Status.FAILED, "没有可索引的文本", 0);
            return;
        }
        if (!unchanged(sourceType, sourceId, next)) {
            chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId, next);
            embed(next);
        }
        record(sourceType, sourceId, fromContent ? KnowledgeSourceState.Status.INDEXED
                : KnowledgeSourceState.Status.NAME_ONLY, null, next.size());
    }

    private void record(String sourceType, String sourceId, KnowledgeSourceState.Status status, String error,
                        int count) {
        if (sources == null) {
            return;
        }
        try {
            sources.save(new KnowledgeSourceState(sourceType, sourceId, status, error, count, Instant.now()));
        } catch (RuntimeException e) {
            log.warn("knowledge source state of {}:{} not kept: {}", sourceType, sourceId, e.getMessage());
        }
    }

    @Override
    public void changedPieces(String sourceType, String sourceId, String title, List<Piece> pieces, String owner,
                              String agentId, String projectId, Instant sourceUpdatedAt) {
        List<KnowledgeChunk> out = new ArrayList<>();
        for (Piece piece : pieces) {
            // A piece longer than a chunk still splits; the slices keep the piece's own place.
            List<KnowledgeChunk> sliced = chunk(sourceType, sourceId, title, piece.text(), owner, agentId, projectId,
                    sourceUpdatedAt);
            boolean placed = piece.locator() != null && !piece.locator().isBlank();
            for (int i = 0; i < sliced.size(); i++) {
                KnowledgeChunk c = sliced.get(i);
                String locator = !placed ? c.locator() : sliced.size() == 1 ? piece.locator()
                        : piece.locator() + " · " + (i + 1);
                out.add(new KnowledgeChunk(c.id(), c.baseId(), c.sourceType(), c.sourceId(), out.size(), c.title(),
                        locator, c.text(), owner, agentId, projectId, sourceUpdatedAt));
            }
        }
        if (out.isEmpty()) {
            chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId, out);
            if (sources != null) {
                sources.remove(sourceType, sourceId);
            }
            return;
        }
        if (!unchanged(sourceType, sourceId, out)) {
            chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId, out);
            embed(out);
        }
        record(sourceType, sourceId, KnowledgeSourceState.Status.INDEXED, null, out.size());
    }

    @Override
    public void removed(String sourceType, String sourceId) {
        chunks.deleteSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId);
        if (sources != null) {
            try {
                sources.remove(sourceType, sourceId);
            } catch (RuntimeException e) {
                log.warn("knowledge source state of {}:{} not removed: {}", sourceType, sourceId, e.getMessage());
            }
        }
    }

    @Override
    public void failed(String sourceType, String sourceId, String error) {
        if (sources == null) {
            return;
        }
        int count = 0;
        try {
            count = sources.find(sourceType, sourceId).map(KnowledgeSourceState::chunks).orElse(0);
            sources.save(new KnowledgeSourceState(sourceType, sourceId, KnowledgeSourceState.Status.FAILED, error,
                    count, Instant.now()));
        } catch (RuntimeException e) {
            log.warn("knowledge source state of {}:{} not kept: {}", sourceType, sourceId, e.getMessage());
        }
    }

    @Override
    public Optional<KnowledgeSourceState> state(String sourceType, String sourceId) {
        return sources == null ? Optional.empty() : sources.find(sourceType, sourceId);
    }

    @Override
    public Map<String, KnowledgeSourceState> states(String sourceType, Collection<String> sourceIds) {
        return sources == null ? Map.of() : sources.find(sourceType, sourceIds);
    }

    @Override
    public Set<String> indexedSources(String sourceType) {
        List<String> ids = chunks.sources(sourceType);
        return ids.isEmpty() ? Set.of() : Set.copyOf(ids);
    }

    /** The same text, titles and places as stored: re-indexing buys nothing and pays the embedding again. */
    private boolean unchanged(String sourceType, String sourceId, List<KnowledgeChunk> next) {
        List<KnowledgeChunk> old = chunks.ofSource(sourceType, sourceId);
        if (old.size() != next.size()) {
            return false;
        }
        for (int i = 0; i < next.size(); i++) {
            KnowledgeChunk a = old.get(i);
            KnowledgeChunk b = next.get(i);
            if (!java.util.Objects.equals(a.text(), b.text()) || !java.util.Objects.equals(a.title(), b.title())
                    || !java.util.Objects.equals(a.locator(), b.locator())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Computes and stores the vectors of freshly indexed chunks, when the company has an embedding model: after the
     * text is indexed, not as part of it. A failure leaves them for the backfill: indexing the text must not fail
     * because the model is unreachable.
     */
    private void embed(List<KnowledgeChunk> chunksOfSource) {
        if (settings != null && KnowledgeSearchSettings.OFF.equals(settings.current().vectorMode())) {
            return; // vectors are off for this company: indexing does not pay for them
        }
        var config = embeddings.config().orElse(null);
        if (config == null || chunksOfSource.isEmpty()) {
            return;
        }
        List<KnowledgeChunk> fresh = List.copyOf(chunksOfSource);
        Runnable work = () -> embedNow(fresh, config);
        // The company goes with the work: the other thread has none of its own.
        Optional<String> company = com.superagent.core.tenant.TenantContext.current();
        embedder.execute(company.isPresent()
                ? () -> com.superagent.core.tenant.TenantContext.run(company.get(), work) : work);
    }

    private void embedNow(List<KnowledgeChunk> chunksOfSource, KnowledgeEmbeddingService.Config config) {
        long tokens = 0;
        RuntimeException firstError = null;
        for (int from = 0; from < chunksOfSource.size(); from += KnowledgeEmbeddingService.PER_REQUEST) {
            List<KnowledgeChunk> batch = chunksOfSource.subList(from,
                    Math.min(chunksOfSource.size(), from + KnowledgeEmbeddingService.PER_REQUEST));
            try {
                KnowledgeEmbeddingService.EmbeddingResult embedded =
                        embeddings.embedAll(batch.stream().map(KnowledgeChunk::text).toList());
                List<KnowledgeChunkStore.ChunkVector> out = new ArrayList<>(batch.size());
                for (int i = 0; i < batch.size(); i++) {
                    float[] vector = embedded.vectors().get(i);
                    out.add(new KnowledgeChunkStore.ChunkVector(batch.get(i).id(), config.model(), vector.length,
                            vector));
                }
                chunks.saveVectors(out);
                tokens += embedded.tokens();
            } catch (RuntimeException e) {
                if (firstError == null) {
                    firstError = e;
                }
            }
        }
        recordUsage(config, tokens);
        if (firstError != null) {
            log.warn("knowledge vectors left for the backfill: {}", firstError.getMessage());
        }
    }

    /** The company pays for indexing: no person is charged, and the usage page can tell it apart by its source. */
    private void recordUsage(KnowledgeEmbeddingService.Config config, long tokens) {
        if (tokens > 0) {
            usage.getObject().record(new UsageContext(null, UsageContext.SOURCE_KNOWLEDGE, null, null, null, null),
                    "[{\"model\":\"" + config.model().replace("\\", "\\\\").replace("\"", "\\\"")
                            + "\",\"input\":" + tokens + "}]");
        }
    }

    static List<KnowledgeChunk> chunk(String sourceType, String sourceId, String title, String text, String owner,
                                      String agentId, String projectId, Instant at) {
        String clean = text == null ? "" : text.strip();
        if (clean.isEmpty()) {
            return List.of();
        }
        List<KnowledgeChunk> out = new ArrayList<>();
        int start = 0;
        int seq = 0;
        while (start < clean.length()) {
            int end = Math.min(clean.length(), start + CHUNK);
            out.add(new KnowledgeChunk(UUID.randomUUID().toString(), KnowledgeBase.BUILTIN_ID, sourceType, sourceId,
                    seq, title, "第 " + (seq + 1) + " 段", clean.substring(start, end), owner, agentId, projectId, at));
            seq++;
            if (end == clean.length()) {
                break;
            }
            start = end - OVERLAP;
        }
        return out;
    }
}
