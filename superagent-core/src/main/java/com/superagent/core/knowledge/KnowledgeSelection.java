package com.superagent.core.knowledge;

/** The scopes a search can be narrowed for: one Agent, or one project. */
public final class KnowledgeSelection {

    public static final String AGENT = "agent";
    public static final String PROJECT = "project";

    private KnowledgeSelection() {
    }

    public static String scope(String raw) {
        String value = raw == null ? "" : raw.strip().toLowerCase(java.util.Locale.ROOT);
        if (!AGENT.equals(value) && !PROJECT.equals(value)) {
            throw new IllegalArgumentException("收窄范围只能是 agent 或 project");
        }
        return value;
    }
}
