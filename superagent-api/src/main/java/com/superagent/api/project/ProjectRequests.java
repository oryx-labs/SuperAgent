package com.superagent.api.project;

import java.util.List;

/** Request bodies for projects. */
public final class ProjectRequests {

    public record Save(String name, String description) {
    }

    public record Members(List<String> usernames) {
    }

    /** A member's role: member or reviewer. */
    public record Role(String role) {
    }

    /** Departments that may read the project besides its members; empty takes that back to members only. */
    public record Departments(List<String> departmentIds) {
    }

    /** A repository; {@code delivery} merge or pr (blank = merge). */
    /** Where the member keeps a repository on their own computer; blank forgets it. */
    public record RepoPath(String path) {
    }

    public record Repo(String name, String location, String defaultBranch, String delivery, String purpose,
                       String mergeRole) {

        public Repo(String name, String location, String defaultBranch, String delivery, String purpose) {
            this(name, location, defaultBranch, delivery, purpose, null);
        }
    }

    public record Brief(String goal, String background, String norms, String glossary) {
    }

    /** An instruction into the project's command queue (a channel or API; the chat box doesn't go through it). */
    public record Command(String source, String sender, String content, String externalKey) {
    }

    public record Memory(String title, String content) {
    }

    /** The project's monthly budget in USD; null or blank takes the budget away. */
    public record Budget(java.math.BigDecimal amount) {
    }

    private ProjectRequests() {
    }
}
