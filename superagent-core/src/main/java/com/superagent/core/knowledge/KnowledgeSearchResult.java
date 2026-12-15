package com.superagent.core.knowledge;

import java.util.List;

/** What a search returned, which bases were actually queried, and which could not be (and why). */
public record KnowledgeSearchResult(
        List<KnowledgeHit> hits,
        List<String> bases,
        List<Unavailable> unavailable) {

    public record Unavailable(String base, String reason) {
    }

    public KnowledgeSearchResult {
        hits = hits == null ? List.of() : List.copyOf(hits);
        bases = bases == null ? List.of() : List.copyOf(bases);
        unavailable = unavailable == null ? List.of() : List.copyOf(unavailable);
    }
}
