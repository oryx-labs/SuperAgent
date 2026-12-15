package com.superagent.core.knowledge;

import java.io.IOException;
import java.util.List;

/**
 * A knowledge base we connect to in code (a document platform's search, a RAG server), queried live as the person
 * searching: nothing is copied or indexed here. Modules contribute adapters; the knowledge module calls the one a
 * base names. Throw {@link KnowledgeAuthRequiredException} when the person's access is missing or refused.
 */
public interface KnowledgeAdapter {

    /** Whose authorisation the adapter searches with. */
    enum Access {
        /** The person's own authorisation of a connector (the Connectors page); the base has no credential of its own. */
        CONNECTOR,
        /** The base's own way in: each person's key, an OAuth sign-in, or none (public). */
        BASE
    }

    /** Stored on the base; stable. */
    String type();

    /** Shown to administrators. */
    String label();

    Access access();

    /** Whether the base needs an https address of the server to query. */
    boolean needsEndpoint();

    /** For {@link Access#CONNECTOR}: whether this person has authorised it (and the company's app is set up). */
    default boolean authorised(String owner) {
        return false;
    }

    /**
     * One search. {@code credential} is the person's own for {@link Access#BASE} adapters (null when the base is
     * public), and null for {@link Access#CONNECTOR} ones, which use the person's connector authorisation themselves.
     */
    List<KnowledgeHit> search(KnowledgeBase base, KnowledgeSearchQuery query, String credential)
            throws IOException, InterruptedException;
}
