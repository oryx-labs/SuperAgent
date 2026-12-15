package com.superagent.core.knowledge;

import java.io.IOException;

/** The person searching has no (working) access to a knowledge base: shown as needing authorisation, not an error. */
public class KnowledgeAuthRequiredException extends IOException {

    public KnowledgeAuthRequiredException(String message) {
        super(message);
    }
}
