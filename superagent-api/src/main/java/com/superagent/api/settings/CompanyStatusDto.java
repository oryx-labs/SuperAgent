package com.superagent.api.settings;

/**
 * A company's state and limits, read-only: the platform system owns them. {@code 0} in a limit means unlimited.
 * {@code users} / {@code runningTasks} / {@code tokensThisMonth} are where the company stands now.
 */
public record CompanyStatusDto(
        boolean enabled,
        int maxUsers,
        int maxRunningTasks,
        long monthlyTokens,
        int users,
        int runningTasks,
        long tokensThisMonth) {
}
