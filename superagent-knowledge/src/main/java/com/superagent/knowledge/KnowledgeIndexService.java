package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeIndex;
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

    private final KnowledgeChunkStore chunks;

    public KnowledgeIndexService(KnowledgeChunkStore chunks) {
        this.chunks = chunks;
    }

    @Override
    public void changed(String sourceType, String sourceId, String title, String text, String owner, String agentId,
                        String projectId, Instant sourceUpdatedAt) {
        chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId,
                chunk(sourceType, sourceId, title, text, owner, agentId, projectId, sourceUpdatedAt));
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
        chunks.replaceSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId, out);
    }

    @Override
    public void removed(String sourceType, String sourceId) {
        chunks.deleteSource(KnowledgeBase.BUILTIN_ID, sourceType, sourceId);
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
