package com.superagent.core.knowledge;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Persistence SPI for what the built-in index knows of each source: whether it is indexed, indexed by its name only,
 * or failed with the reason. The file and administration pages read it; the reconciler retries failed and missing
 * sources.
 */
public interface KnowledgeSourceStore {

    void save(KnowledgeSourceState state);

    Optional<KnowledgeSourceState> find(String sourceType, String sourceId);

    /** The states of these sources, by source id; ids without one are absent. */
    Map<String, KnowledgeSourceState> find(String sourceType, Collection<String> sourceIds);

    List<KnowledgeSourceState> list(String sourceType);

    void remove(String sourceType, String sourceId);
}
