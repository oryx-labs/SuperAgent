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
    /** How many review findings a delivery went with, unfixed by a person's choice; 0 for a clean delivery. */
    DELIVERED_WITH_ISSUES,
    /** The fixer found the criteria, the tests and the request contradict each other and handed it to a person. */
    SPEC_CLASH
}
