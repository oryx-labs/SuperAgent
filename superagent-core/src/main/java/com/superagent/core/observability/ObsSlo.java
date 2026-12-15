package com.superagent.core.observability;

/**
 * A company's service-level objective for task runs: the share that should finish successfully and the p95 latency
 * budget over a window. One row per company; defaults apply until an administrator saves one.
 */
public record ObsSlo(String name, int windowDays, double targetSuccessRate, long p95BudgetMs, boolean enabled) {

    public ObsSlo {
        name = name == null || name.isBlank() ? "默认 SLO" : name.strip();
        windowDays = Math.max(1, Math.min(90, windowDays));
        targetSuccessRate = Math.max(0, Math.min(1, targetSuccessRate));
        p95BudgetMs = Math.max(0, p95BudgetMs);
    }

    public static ObsSlo defaults() {
        return new ObsSlo("默认 SLO", 7, 0.95, 30_000, true);
    }
}
