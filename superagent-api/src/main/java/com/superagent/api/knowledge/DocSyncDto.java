package com.superagent.api.knowledge;

import java.util.List;

/** Which external document spaces are synced into the built-in knowledge base, and how their last run went. */
public record DocSyncDto(List<Source> sources, List<TargetView> targets) {

    public record Source(String id, String label) {
    }

    /**
     * One synced space. {@code lastError} and {@code nextAt} are set while it is backing off after a failure; both
     * are epoch milliseconds (UTC).
     */
    public record TargetView(String source, String sourceLabel, String space, String name, int docs, int failures,
                             Long lastSyncAt, Long nextAt, String lastError) {
    }

    /** One space the administrator picked; {@code name} is a label for the page (optional). */
    public record TargetInput(String source, String space, String name) {
    }

    public record SaveRequest(List<TargetInput> targets) {
    }
}
