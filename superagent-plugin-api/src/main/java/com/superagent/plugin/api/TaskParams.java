package com.superagent.plugin.api;

/**
 * What a task was set up with besides its title and brief: a code location and how to deliver ({@code repo},
 * {@code branch}, {@code delivery}: the flows that work in a repository read them), the work type it runs, and
 * {@code humanMerge}: delivery there waits for a person to merge. The platform decides when it does; the flow only stops.
 */
public record TaskParams(String repo, String branch, String delivery, String workType, String size, boolean humanMerge) {

    public TaskParams(String repo, String branch, String delivery, String workType, String size) {
        this(repo, branch, delivery, workType, size, false);
    }

    public TaskParams(String repo, String branch, String delivery, String workType) {
        this(repo, branch, delivery, workType, null, false);
    }
}
