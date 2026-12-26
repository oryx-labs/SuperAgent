package com.superagent.api.settings;

/**
 * A company's state and limits; its administrators set the limits, {@code 0} means unlimited.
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
