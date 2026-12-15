package com.superagent.api.observability;

/** What an administrator changes; the computed fields are never accepted from the client. */
public record ObsSloUpdateDto(
        String name,
        int windowDays,
        double targetSuccessRate,
        long p95BudgetMs,
        boolean enabled) {
}
