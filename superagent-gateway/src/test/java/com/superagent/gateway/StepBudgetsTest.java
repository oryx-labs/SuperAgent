package com.superagent.gateway;

import com.superagent.core.gateway.RunAttribution;
import com.superagent.core.gateway.WorkerGateway;
import com.superagent.core.usage.UsageRecord;
import com.superagent.core.usage.UsageStore;
import com.superagent.platform.settings.SettingsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** One task step stops (429) once it is past its spend, time or tool-call budget. */
class StepBudgetsTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final SettingsService settings = mock(SettingsService.class);
    private final List<UsageRecord> rows = new ArrayList<>();
    private final UsageStore store = new UsageStore() {
        @Override public void save(UsageRecord record) { rows.add(record); }
        @Override public UsageRecord latestChatTurn(String sessionId) { return null; }
        @Override public List<UsageRecord> forTask(String taskId) { return List.copyOf(rows); }
        @Override public List<UsageRecord> forRun(String runId) {
            return rows.stream().filter(r -> runId.equals(r.runId())).toList();
        }
        @Override public List<UsageRecord> between(String user, Instant from, Instant to) { return List.of(); }
    };

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    private final StepBudgets budgets = new StepBudgets(provider(settings), provider(store), CLOCK);

    private static ModelRunGrant grant(String runId, String taskId) {
        return new ModelRunGrant("tok", "acme", "alice", "k1", "turn", runId, "claude", "claude-sonnet-4",
                RunAttribution.of("ag1", taskId, null, "msg", "develop"), NOW.plus(Duration.ofHours(1)), false,
                java.util.Set.of("claude-sonnet-4"));
    }

    private static UsageRecord usage(String runId, String taskId, Double costUsd, int toolCalls, long durationMs,
                                     Instant at) {
        return new UsageRecord(java.util.UUID.randomUUID().toString(), at, "alice", "task", "ag1", taskId, null,
                "claude", "claude-sonnet-4", 10, 0, 0, 0, 5, 0, 0, costUsd, null, "msg", null, "develop", 1,
                toolCalls, durationMs, "ok", runId);
    }

    @Test
    void aStepOverItsSpendBudgetIsRefusedAndOneUnderItRuns() {
        when(settings.stepBudgetUsd()).thenReturn(1.0);
        rows.add(usage("run-1", "task-1", 0.4, 2, 1_000, NOW.minusSeconds(30)));
        assertThatCode(() -> budgets.check(grant("run-1", "task-1"))).doesNotThrowAnyException();
        rows.add(usage("run-1", "task-1", 0.7, 3, 2_000, NOW.minusSeconds(5)));
        assertThatThrownBy(() -> budgets.check(grant("run-1", "task-1")))
                .isInstanceOf(WorkerGateway.RateLimited.class).hasMessageContaining("费用预算");
        assertThatCode(() -> budgets.check(grant("run-2", "task-1")))
                .as("another run's rows don't count").doesNotThrowAnyException();
    }

    @Test
    void aStepOverItsTimeOrToolBudgetIsRefusedAndChatRunsAreNotBudgeted() {
        when(settings.stepBudgetMinutes()).thenReturn(30);
        rows.add(usage("run-1", "task-1", null, 0, 31 * 60_000L, NOW.minusSeconds(10)));
        assertThatThrownBy(() -> budgets.check(grant("run-1", "task-1")))
                .isInstanceOf(WorkerGateway.RateLimited.class).hasMessageContaining("时长预算");
        assertThatCode(() -> budgets.check(grant("run-1", null)))
                .as("only task steps are budgeted").doesNotThrowAnyException();

        when(settings.stepBudgetMinutes()).thenReturn(0);
        when(settings.stepBudgetToolCalls()).thenReturn(5);
        rows.clear();
        rows.add(usage("run-3", "task-1", null, 5, 100, NOW.minusSeconds(1)));
        assertThatThrownBy(() -> budgets.check(grant("run-3", "task-1")))
                .isInstanceOf(WorkerGateway.RateLimited.class).hasMessageContaining("工具调用预算");
    }

    @Test
    void noLimitsMeansNoChecks() {
        assertThatCode(() -> budgets.check(grant("run-1", "task-1"))).doesNotThrowAnyException();
    }
}
