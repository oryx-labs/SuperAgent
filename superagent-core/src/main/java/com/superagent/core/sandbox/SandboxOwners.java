package com.superagent.core.sandbox;

/**
 * What happens to persistent sandboxes when their owners come and go: an employee is created (one personal sandbox
 * is assigned), a project is created (one project sandbox), and an employee leaves (their sandbox is removed, or
 * handed to another employee). Implemented where Workers are known; absent in tests and single-module runs.
 */
public interface SandboxOwners {

    /** Assigns a personal sandbox to the employee {@code userId} (a record only; its container starts on first use). */
    void assignPersonal(String userId);

    /** Assigns a project sandbox to project {@code projectId}. */
    void assignProject(String projectId);

    /** Hands {@code fromUserId}'s sandbox to {@code toUserId}: ownership changes, the data stays where it is. */
    void handoverPersonal(String fromUserId, String toUserId);

    /** Removes the employee's sandbox and its data. */
    void removePersonal(String userId);

    /** Removes the project's sandbox and its data. */
    void removeProject(String projectId);
}
