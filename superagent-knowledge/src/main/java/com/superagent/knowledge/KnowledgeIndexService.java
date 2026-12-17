package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Turns a source's text into chunks in the built-in base. One source is replaced whole, never half old and half new. */
@Service
public class KnowledgeIndexService implements KnowledgeIndex {

    static final int CHUNK = 800;
    static final int OVERLAP = 100;
    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexService.class);
    /** Chunks embedded per request: endpoints take a batch, and this keeps one call from being huge. */
    static final int EMBED_BATCH = 16;

    private final KnowledgeChunkStore chunks;
    private final KnowledgeEmbeddingService embeddings;
    /** Resolved on use: the usage recorder reaches back to the project service, which indexes through here. */
    private final org.springframework.beans.factory.ObjectProvider<UsageRecorder> usage;
    private KnowledgeSearchSettings settings; // optional: vectors off skips the embedding at indexing too

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSearchSettings(KnowledgeSearchSettings settings) {
        this.settings = settings;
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
        List<KnowledgeChunk> chunksOfSource = chunk(sourceType, sourceId, title, text, owner, agentId, projectId,
                sourceUpdatedAt);
        if (unchanged(sourceType, sourceId, chunksOfSource)) {
            return;
        }
        chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId, chunksOfSource);
        embed(chunksOfSource);
    }

    @Override
    public void changedPieces(String sourceType, String sourceId, String title, List<Piece> pieces, String owner,
                              String agentId, String projectId, Instant sourceUpdatedAt) {
        List<KnowledgeChunk> out = new ArrayList<>();
        for (Piece piece : pieces) {
            // A piece longer than a chunk still splits; the slices keep the piece's own place.
            for (KnowledgeChunk c : chunk(sourceType, sourceId, title, piece.text(), owner, agentId, projectId,
                    sourceUpdatedAt)) {
                out.add(new KnowledgeChunk(c.id(), c.baseId(), c.sourceType(), c.sourceId(), out.size(), c.title(),
                        piece.locator(), c.text(), owner, agentId, projectId, sourceUpdatedAt));
            }
        }
        if (unchanged(sourceType, sourceId, out)) {
            return;
        }
        chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId, out);
        embed(out);
    }

    @Override
    public void removed(String sourceType, String sourceId) {
        chunks.deleteSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId);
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
     * Computes and stores the vectors of freshly indexed chunks, when the company has an embedding model. A failure
     * leaves them for the backfill: indexing the text must not fail because the model is unreachable.
     */
    private void embed(List<KnowledgeChunk> chunksOfSource) {
        if (settings != null && KnowledgeSearchSettings.OFF.equals(settings.current().vectorMode())) {
            return; // vectors are off for this company: indexing does not pay for them
        }
        var config = embeddings.config().orElse(null);
        if (config == null || chunksOfSource.isEmpty()) {
            return;
        }
        try {
            for (int from = 0; from < chunksOfSource.size(); from += EMBED_BATCH) {
                List<KnowledgeChunk> batch = chunksOfSource.subList(from, Math.min(chunksOfSource.size(), from + EMBED_BATCH));
                KnowledgeEmbeddingService.EmbeddingResult embedded =
                        embeddings.embedAll(batch.stream().map(KnowledgeChunk::text).toList());
                List<KnowledgeChunkStore.ChunkVector> out = new ArrayList<>(batch.size());
                for (int i = 0; i < batch.size(); i++) {
                    out.add(new KnowledgeChunkStore.ChunkVector(batch.get(i).id(), config.model(), config.dim(),
                            embedded.vectors().get(i)));
                }
                chunks.saveVectors(out);
                recordUsage(config, embedded.tokens());
            }
        } catch (RuntimeException e) {
            log.warn("knowledge vectors left for the backfill: {}", e.getMessage());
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
