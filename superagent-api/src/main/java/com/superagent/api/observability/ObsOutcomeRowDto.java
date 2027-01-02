package com.superagent.api.observability;

/**
 * How one kind of work's tasks turned out for one model, project or person ({@code key}): each column over its own
 * denominator — first passes over the tasks that were verified, issues over the tasks that said how they were
 * delivered ({@code delivered}: 0 where a kind of work doesn't), accepts
 * over the reviewers' decisions.
 */
public record ObsOutcomeRowDto(String flow, String key, int ended, int done, int verified, int firstPass,
                               int delivered, int withIssues, double issuesLeft, int specClashes, int decisions, int accepted) {
}
