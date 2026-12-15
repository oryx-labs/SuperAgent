package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearchQuery;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** An adapter for tests: answers one hit per search and remembers the credential it was handed. */
class FakeAdapter implements KnowledgeAdapter {

    final String type;
    final Access access;
    final Set<String> authorised;
    final List<String> credentials = new ArrayList<>();

    FakeAdapter(String type, Access access, Set<String> authorised) {
        this.type = type;
        this.access = access;
        this.authorised = authorised;
    }

    public String type() {
        return type;
    }

    public String label() {
        return type;
    }

    public Access access() {
        return access;
    }

    public boolean needsEndpoint() {
        return access == Access.BASE;
    }

    @Override
    public boolean authorised(String owner) {
        return authorised.contains(owner);
    }

    public List<KnowledgeHit> search(KnowledgeBase base, KnowledgeSearchQuery query, String credential) {
        credentials.add(credential);
        return List.of(new KnowledgeHit(base.id(), base.name(), "document", type + ":1", "命中", null, "片段",
                null, null, 1.0));
    }
}
