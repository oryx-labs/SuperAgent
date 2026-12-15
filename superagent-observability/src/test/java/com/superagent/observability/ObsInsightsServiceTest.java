package com.superagent.observability;

import com.superagent.core.observability.ObsStatus;
import com.superagent.core.task.TaskModelChoice;
import com.superagent.core.task.TaskModelChoiceStore;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Drill-downs, quality and cost views, run down to the SQL on H2. */
class ObsInsightsServiceTest {

    private final ObsH2 db = new ObsH2();
    private final ObsInsightsService service = new ObsInsightsService(db.detail, mock(TaskStore.class), db.stats);
    private final Instant now = Instant.now();

    @Test
    void breakdownByPersonAddsEachRunsLedgerCost() {
        TenantContext.run(ObsH2.COMPANY, () -> {
            run("a", "ada", ObsStatus.OK, 1.0, Map.of());
            run("b", "ada", ObsStatus.ERROR, 2.0, Map.of());
            run("c", "bob", ObsStatus.OK, 0.5, Map.of());

            var rows = service.breakdown(null, now.plusSeconds(60), "user");

            assertThat(rows).extracting(r -> r.key()).containsExactly("ada", "bob");
            assertThat(rows.get(0)).satisfies(r -> {
                assertThat(r.traces()).isEqualTo(2);
                assertThat(r.done()).isEqualTo(1);
                assertThat(r.failed()).isEqualTo(1);
                assertThat(r.costUsd()).isEqualTo(3.0);
            });
            assertThat(service.breakdown(null, now.plusSeconds(60), "project")).singleElement()
                    .satisfies(r -> assertThat(r.key()).isEqualTo("（无）"));
        });
    }

    @Test
    void costInsightsSeparateWasteAndFlagTasksFarAboveTheMedian() {
        TenantContext.run(ObsH2.COMPANY, () -> {
            run("a", "ada", ObsStatus.OK, 1.0, Map.of());
            db.detail.saveModelCall(ObsH2.call("task:a", "claude", 0.2, ObsStatus.ERROR, now));
            run("b", "ada", ObsStatus.OK, 1.0, Map.of());
            run("c", "ada", ObsStatus.OK, 10.0, Map.of("title", "大任务"));
            run("d", "ada", ObsStatus.ERROR, 3.0, Map.of());

            var c = service.costs(null, now.plusSeconds(60));

            assertThat(c.totalUsd()).isCloseTo(15.2, within(1e-9));
            assertThat(c.failedRunUsd()).isEqualTo(3.0);
            assertThat(c.errorCallUsd()).isCloseTo(0.2, within(1e-9));
            assertThat(c.successes()).isEqualTo(3);
            assertThat(c.costPerSuccessUsd()).isCloseTo(12.2 / 3, within(1e-9));
            assertThat(c.medianTaskUsd()).isCloseTo(2.1, within(1e-9)); // 1, 1.2, 3, 10
            assertThat(c.anomalies()).singleElement().satisfies(a -> {
                assertThat(a.traceId()).isEqualTo("task:c");
                assertThat(a.title()).isEqualTo("大任务");
            });
        });
    }

    @Test
    void qualityIsRatedPerKindOfWorkAndModel() {
        TenantContext.run(ObsH2.COMPANY, () -> {
            run("a", "ada", ObsStatus.OK, 1, Map.of("flow", "general", "model", "haiku"));
            run("b", "ada", ObsStatus.ERROR, 1, Map.of("flow", "general", "model", "haiku"));
            run("c", "ada", ObsStatus.OK, 1, Map.of("flow", "coding", "model", "opus"));
            signal("a", 1);
            signal("b", 0);
            signal("c", 1);

            var rows = service.quality(null, now.plusSeconds(60));

            assertThat(rows).satisfiesExactly(
                    coding -> assertThat(coding.rate()).isEqualTo(1.0),
                    general -> {
                        assertThat(general.model()).isEqualTo("haiku");
                        assertThat(general.count()).isEqualTo(2);
                        assertThat(general.rate()).isEqualTo(0.5);
                    });
        });
    }

    @Test
    void routingSaysWhenItCountedOnlyTheNewestTasks() {
        TaskModelChoiceStore choices = mock(TaskModelChoiceStore.class);
        when(choices.list(anyString())).thenReturn(List.of(new TaskModelChoice("t", 1, TaskModelChoice.BY_JUDGE,
                "easy", "basic", "haiku", "claude", "opus", "", "", now)));
        service.setChoices(choices);
        TenantContext.run(ObsH2.COMPANY, () -> {
            for (int i = 0; i <= ObsInsightsService.ROUTING_TASKS; i++) {
                db.detail.saveTrace(ObsH2.task("t" + i, "ada", ObsStatus.OK, now.minusSeconds(i), 10, Map.of()));
            }

            var r = service.routing(null, now.plusSeconds(60));

            assertThat(r.truncated()).isTrue();
            assertThat(r.tasksCounted()).isEqualTo(ObsInsightsService.ROUTING_TASKS);
            assertThat(r.rows()).singleElement().satisfies(row -> assertThat(row.count()).isEqualTo(ObsInsightsService.ROUTING_TASKS));
        });
    }

    private void run(String id, String user, ObsStatus status, double cost, Map<String, Object> summary) {
        db.detail.saveTrace(ObsH2.task(id, user, status, now.minusSeconds(60), 1_000, summary));
        db.detail.saveModelCall(ObsH2.call("task:" + id, "claude", cost, ObsStatus.OK, now));
    }

    private void signal(String task, double value) {
        db.detail.saveQuality(new com.superagent.core.observability.QualitySignal(java.util.UUID.randomUUID().toString(),
                "task:" + task, task, com.superagent.core.observability.QualityType.SUCCESS, value, "SYSTEM", 1.0, now));
    }
}
