package com.superagent.core.knowledge;

import java.util.List;

/**
 * One query over knowledge bases. Empty {@code bases} means every enabled base; {@code types} filters source
 * types inside the bases. The owner / agent / project are the scope the caller may see.
 * {@code ownMemory}: only this agent's own memory facts in the built-in base; no external base is asked and the
 * agent's narrowing does not apply (its memory is always its own).
 */
public record KnowledgeSearchQuery(
        String query,
        List<String> bases,
        List<String> types,
        String owner,
        String agentId,
        String projectId,
        int limit,
        boolean ownMemory) {

    public static final String MEMORY_FACT = "memory_fact";

    public KnowledgeSearchQuery {
        bases = bases == null ? List.of() : List.copyOf(bases);
        types = types == null ? List.of() : List.copyOf(types);
        limit = limit <= 0 ? 8 : Math.min(limit, 50);
        if (ownMemory) {
            if (agentId == null || agentId.isBlank()) {
                throw new IllegalArgumentException("ownMemory needs an agent");
            }
            bases = List.of(KnowledgeBase.BUILTIN_ID);
            types = List.of(MEMORY_FACT);
        }
    }

    public KnowledgeSearchQuery(String query, List<String> bases, List<String> types, String owner, String agentId,
                                String projectId, int limit) {
        this(query, bases, types, owner, agentId, projectId, limit, false);
    }

    /** What {@code memory_search} asks: this agent's own memory facts, nothing else. */
    public static KnowledgeSearchQuery ownMemory(String query, String owner, String agentId, int limit) {
        return new KnowledgeSearchQuery(query, List.of(), List.of(), owner, agentId, null, limit, true);
    }
}
