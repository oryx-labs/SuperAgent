package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/** Searches the built-in base's local index, scoped to what the caller may see. */
@Component
public class BuiltinKnowledgeSearcher {

    private final KnowledgeChunkStore chunks;

    public BuiltinKnowledgeSearcher(KnowledgeChunkStore chunks) {
        this.chunks = chunks;
    }

    public List<KnowledgeHit> search(KnowledgeSearchQuery query) {
        int perBase = Math.min(50, Math.max(query.limit() * 3, query.limit()));
        return chunks.search(query.query(), query.owner(), query.agentId(), query.projectId(), perBase).stream()
                .filter(c -> query.types().isEmpty() || query.types().contains(c.sourceType()))
                // Its own memory only: the scope above also lets in what the person may see of other agents.
                .filter(c -> !query.ownMemory() || query.agentId().equals(c.agentId()))
                .limit(query.limit())
                .map(c -> hit(c, query.query()))
                .toList();
    }

    private static KnowledgeHit hit(KnowledgeChunk c, String query) {
        return new KnowledgeHit(KnowledgeBase.BUILTIN_ID, "内置", c.sourceType(),
                c.sourceType() + ":" + c.sourceId() + "#" + c.seq(), c.title(), c.locator(),
                snippet(c.text(), query), null, c.sourceUpdatedAt(), 1.0);
    }

    /** The hit's surroundings, so the agent sees where the query (its first word to occur) actually is. */
    static String snippet(String text, String query) {
        String clean = text == null ? "" : text.strip();
        if (clean.isEmpty()) {
            return "";
        }
        String lower = clean.toLowerCase(Locale.ROOT);
        int at = -1;
        for (String word : (query == null ? "" : query.toLowerCase(Locale.ROOT)).split("\\s+")) {
            int i = word.isBlank() ? -1 : lower.indexOf(word);
            if (i >= 0 && (at < 0 || i < at)) {
                at = i;
            }
        }
        int from = at < 0 ? 0 : Math.max(0, at - 150);
        int to = Math.min(clean.length(), from + 300);
        return (from > 0 ? "…" : "") + clean.substring(from, to) + (to < clean.length() ? "…" : "");
    }
}
