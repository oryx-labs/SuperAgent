package com.superagent.core.observability;

/** What a quality signal says; deliberately several signals, never one combined score. */
public enum QualityType {
    SUCCESS,
    CHECK_PASS,
    REVIEW_PASS,
    REWORK,
    HUMAN_INTERVENTION,
    USER_ACCEPT,
    USER_EDIT,
    /** A person had it delivered with review findings left unfixed; the value is how many (the quality page averages it). */
    DELIVERED_WITH_ISSUES,
    /** The fixer found the criteria, the tests and the request contradict each other and handed it to a person. */
    SPEC_CLASH
}
