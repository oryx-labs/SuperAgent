package com.superagent.core.knowledge;

/**
 * The one search an agent, the search page and memory all use. Implemented by the knowledge module; other modules
 * depend on this interface only, so a deployment without the module still compiles (and can use a no-op).
 */
public interface KnowledgeSearch {

    KnowledgeSearchResult search(KnowledgeSearchQuery query);
}
