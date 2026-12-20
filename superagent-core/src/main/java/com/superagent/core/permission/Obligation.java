package com.superagent.core.permission;

/** A condition the caller must apply when a decision is allowed (for example, an extra confirmation). */
public record Obligation(String type, Object value) {

    /** The caller must have the initiator confirm this call before carrying it out. */
    public static final String REQUIRE_CONFIRM = "require_confirm";
    /** The caller must cap the size of the result passed back to the model. */
    public static final String MAX_RESULT_BYTES = "max_result_bytes";

    public static Obligation requireConfirm() {
        return new Obligation(REQUIRE_CONFIRM, Boolean.TRUE);
    }

    public static Obligation maxResultBytes(long bytes) {
        return new Obligation(MAX_RESULT_BYTES, bytes);
    }
}
