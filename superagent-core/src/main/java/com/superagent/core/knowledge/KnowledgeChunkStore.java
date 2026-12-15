package com.superagent.core.knowledge;

import java.util.List;

/**
 * The built-in base's local index. {@code replaceSource} keeps one source whole (delete old chunks, write new ones);
 * {@code search} is scoped to what the caller may see: their own sources, their agent, or their project.
 */
public interface KnowledgeChunkStore {

    void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks);

    void deleteSource(String baseId, String sourceType, String sourceId);

    List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId, int limit);
}
