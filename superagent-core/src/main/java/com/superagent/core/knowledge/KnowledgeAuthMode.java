package com.superagent.core.knowledge;

/**
 * How a person authorises an external knowledge base: OAuth, their own key, nothing for a public one, or (a code
 * adapter over a connector) their own authorisation of that connector on the Connectors page.
 */
public enum KnowledgeAuthMode {
    OAUTH,
    PER_USER_KEY,
    NONE,
    CONNECTOR
}
