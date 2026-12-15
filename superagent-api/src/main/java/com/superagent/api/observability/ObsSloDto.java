package com.superagent.api.observability;

import java.time.Instant;

/** SLO settings plus the freshly computed state for the current window. */
public record ObsSloDto(
        String name,
        int windowDays,
        double targetSuccessRate,
        long p95BudgetMs,
        boolean enabled,
        Instant from,
        Instant to,
        int traces,
        double successRate,
        long p95Ms,
        double errorBudgetRemaining,
        String status) {
}
