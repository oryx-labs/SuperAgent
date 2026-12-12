package com.superagent.api.project;

import java.util.List;

/** Request bodies for projects. */
public final class ProjectRequests {

    public record Save(String name, String description) {
    }

    public record Members(List<String> usernames) {
    }

    /** Departments that may read the project besides its members; empty takes that back to members only. */
    public record Departments(List<String> departmentIds) {
    }

    /** A repository; {@code delivery} merge or pr (blank = merge). */
    /** Where the member keeps a repository on their own computer; blank forgets it. */
    public record RepoPath(String path) {
    }

    public record Repo(String name, String location, String defaultBranch, String delivery, String purpose) {
    }

    public record Brief(String goal, String background, String norms, String glossary) {
    }

    public record Memory(String title, String content) {
    }

    private ProjectRequests() {
    }
}
