package com.superagent.core.observability;

/** What a quality signal says; deliberately several signals, never one combined score. */
public enum QualityType {
    SUCCESS,
    CHECK_PASS,
    REVIEW_PASS,
    REWORK,
    HUMAN_INTERVENTION,
    USER_ACCEPT,
    USER_EDIT
}
