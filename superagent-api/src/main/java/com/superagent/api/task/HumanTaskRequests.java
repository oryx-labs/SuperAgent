package com.superagent.api.task;

/** Bodies for handing a task to a person and for what they do with it. */
public final class HumanTaskRequests {

    /** {@code assigneeType}: agent or user; {@code userId} is required for a user. */
    public record Assign(String assigneeType, String userId) {
    }

    public record Reason(String reason) {
    }

    public record Note(String note) {
    }

    private HumanTaskRequests() {
    }
}
