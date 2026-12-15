package com.superagent.api.task;

/** A user's verdict on a delivered task: accepted, or needs another edit. */
public record TaskFeedbackRequest(boolean accepted) {
}
