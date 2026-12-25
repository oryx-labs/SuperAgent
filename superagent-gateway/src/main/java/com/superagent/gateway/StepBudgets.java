package com.superagent.gateway;

import com.superagent.core.gateway.WorkerGateway;
import com.superagent.core.usage.UsageRecord;
import com.superagent.core.usage.UsageStore;
import com.superagent.platform.settings.SettingsService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-step budgets: a task step stops once it has spent, run for or called tools past the company's limits (0 = no
 * limit). Checked on every key ask, so a step over budget gets a 429 and can't call the model again. The step's usage
 * is read from its managed run's usage rows (the gateway's settlements plus the CLI's own rows, which carry the tool
 * count and the elapsed time).
 */
@Component
public class StepBudgets {

    private static final Duration KEEP_STARTED = Duration.ofHours(2);

    private final ObjectProvider<SettingsService> settings;
    private final ObjectProvider<UsageStore> usage;
    private final Clock clock;
    private final Map<String, Instant> startedAt = new ConcurrentHashMap<>(); // runId → its first key ask

    public StepBudgets(ObjectProvider<SettingsService> settings, ObjectProvider<UsageStore> usage, Clock clock) {
        this.settings = settings;
        this.usage = usage;
        this.clock = clock;
    }

    /** Throws {@link WorkerGateway.RateLimited} (a 429 to the CLI) when this run's step is over budget. */
    public void check(ModelRunGrant grant) {
        if (grant == null || grant.runId() == null || grant.attribution().taskId() == null) {
            return; // only task steps are budgeted
        }
        SettingsService s = settings == null ? null : settings.getIfAvailable();
        UsageStore store = usage == null ? null : usage.getIfAvailable();
        if (s == null || store == null) {
            return;
        }
        double maxUsd = s.stepBudgetUsd();
        int maxMinutes = s.stepBudgetMinutes();
        int maxToolCalls = s.stepBudgetToolCalls();
        if (maxUsd <= 0 && maxMinutes <= 0 && maxToolCalls <= 0) {
            return;
        }
        Instant now = clock.instant();
        Instant first = startedAt.computeIfAbsent(grant.runId(), k -> now);
        if (startedAt.size() > 4096) {
            startedAt.values().removeIf(t -> t.isBefore(now.minus(KEEP_STARTED)));
        }
        List<UsageRecord> rows = store.forRun(grant.runId());
        double spent = rows.stream().map(UsageRecord::costUsd).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).sum();
        int tools = rows.stream().mapToInt(UsageRecord::toolCalls).max().orElse(0);
        long elapsedMs = rows.stream().mapToLong(UsageRecord::durationMs).max().orElse(0);
        long elapsed = elapsedMs;
        long sinceFirstRow = rows.stream().map(UsageRecord::at).filter(Objects::nonNull).min(Instant::compareTo)
                .map(t -> Duration.between(t, now).toMillis()).orElse(0L);
        elapsedMs = Math.max(Math.max(elapsed, sinceFirstRow), Duration.between(first, now).toMillis());

        if (maxUsd > 0 && spent >= maxUsd) {
            throw new WorkerGateway.RateLimited(0, "本步骤的费用预算已用尽（$" + String.format("%.2f", spent)
                    + "，上限 $" + String.format("%.2f", maxUsd) + "），步骤已停止");
        }
        if (maxMinutes > 0 && elapsedMs >= maxMinutes * 60_000L) {
            throw new WorkerGateway.RateLimited(0, "本步骤的时长预算已用尽（上限 " + maxMinutes + " 分钟），步骤已停止");
        }
        if (maxToolCalls > 0 && tools >= maxToolCalls) {
            throw new WorkerGateway.RateLimited(0, "本步骤的工具调用预算已用尽（" + tools + " 次，上限 " + maxToolCalls
                    + " 次），步骤已停止");
        }
    }
}
