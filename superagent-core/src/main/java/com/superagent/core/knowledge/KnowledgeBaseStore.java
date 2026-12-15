package com.superagent.core.knowledge;

import java.util.List;
import java.util.Optional;

/**
 * Knowledge bases of the current company, each person's authorisation for the external ones, and the Agent / project
 * narrowing of which bases a search covers.
 */
public interface KnowledgeBaseStore {

    List<KnowledgeBase> list();

    Optional<KnowledgeBase> find(String id);

    KnowledgeBase save(KnowledgeBase base);

    void delete(String id);

    Optional<KnowledgeBaseAuth> auth(String baseId, String owner);

    List<KnowledgeBaseAuth> auths(String owner);

    void saveAuth(KnowledgeBaseAuth auth);

    /** Drops everyone's authorisation for a base (its address changed, or it was deleted). */
    void deleteAuths(String baseId);

    /** The bases an Agent / project is narrowed to; empty when it has no narrowing (then every enabled base). */
    List<String> selection(String scopeType, String scopeId);

    /** An empty list removes the narrowing. */
    void saveSelection(String scopeType, String scopeId, List<String> baseIds);
}
