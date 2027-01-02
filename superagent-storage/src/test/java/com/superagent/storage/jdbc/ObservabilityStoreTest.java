package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsSlo;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.QualityType;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Trace, span, model-call and quality detail on PostgreSQL. */
@ExtendWith(InCompany.class)
class ObservabilityStoreTest {

    private static PgObservabilityStore store() {
        JdbcTemplate jdbc = PgTestDb.fresh("obs");
        return new PgObservabilityStore(jdbc);
    }

    @Test
    void oneTraceKeepsItsSpansCallsAndSignals() {
        PgObservabilityStore store = store();
        Instant now = Instant.now();
        store.saveTrace(trace("task:t1", ObsStatus.RUNNING, now));
        store.saveSpan(span("s1", "task:t1", ObsKind.QUEUE, now, now.plusSeconds(2), ObsStatus.OK));
        store.saveSpan(span("s2", "task:t1", ObsKind.MODEL, now.plusSeconds(2), now.plusSeconds(20), ObsStatus.OK));
        store.saveModelCall(call("c1", "task:t1", "claude", 1.25, now.plusSeconds(2)));
        store.saveQuality(quality("q1", "task:t1", QualityType.SUCCESS, 1, now.plusSeconds(20)));
        store.saveTrace(trace("task:t1", ObsStatus.OK, now));

        assertThat(store.findTrace("task:t1")).get().satisfies(t -> {
            assertThat(t.status()).isEqualTo(ObsStatus.OK);
            assertThat(t.summary()).containsEntry("title", "写周报");
        });
        assertThat(store.spans("task:t1")).extracting(ObsSpan::id).containsExactly("s1", "s2");
        assertThat(store.modelCalls("task:t1")).extracting(ObsModelCall::model).containsExactly("claude");
        assertThat(store.qualitySignals("task:t1")).extracting(QualitySignal::type)
                .containsExactly(QualityType.SUCCESS);

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.findTrace("task:t1")).isEmpty();
            assertThat(store.spans("task:t1")).isEmpty();
            assertThat(store.modelCallsBetween(now.minusSeconds(60), now.plusSeconds(60), 10)).isEmpty();
        });
    }

    @Test
    void aSignalOfATypeThisVersionDoesNotKnowIsSkippedNotFatal() {
        JdbcTemplate jdbc = PgTestDb.fresh("obs");
        PgObservabilityStore store = new PgObservabilityStore(jdbc);
        Instant now = Instant.now();
        // What a newer version wrote, read by this one after a rollback.
        jdbc.update("INSERT INTO obs_quality_signal (company_id, id, trace_id, task_id, type, signal_value, source, "
                + "confidence, created_at) VALUES (?, 'q-new', 'task:t9', 't9', 'SOMETHING_NEWER', 1, 'SYSTEM', 1, ?)",
                TenantSchema.company(), PgTime.ts(now));
        store.saveQuality(quality("q-clash", "task:t9", QualityType.SPEC_CLASH, 1, now.plusSeconds(1)));

        assertThat(store.qualitySignals("task:t9")).extracting(QualitySignal::type)
                .containsExactly(QualityType.SPEC_CLASH);
        assertThat(store.qualityBetween(now.minusSeconds(60), now.plusSeconds(60), 10)).extracting(QualitySignal::type)
                .containsExactly(QualityType.SPEC_CLASH);
    }

    @Test
    void oldRollupsAreRemovedOnlyForThisCompany() {
        PgObservabilityStore store = store();
        Instant now = Instant.now();
        store.saveCostRollup(new com.superagent.core.observability.CostRollup(now.minus(400, ChronoUnit.DAYS), "DAY",
                "claude", 1, 1.0, 10, 20));
        store.saveCostRollup(new com.superagent.core.observability.CostRollup(now.minus(1, ChronoUnit.DAYS), "DAY",
                "claude", 1, 1.0, 10, 20));
        TenantContext.run(InCompany.OTHER, () -> store.saveCostRollup(new com.superagent.core.observability.CostRollup(
                now.minus(400, ChronoUnit.DAYS), "DAY", "claude", 1, 1.0, 10, 20)));

        assertThat(store.deleteRollupsBefore(now.minus(396, ChronoUnit.DAYS))).isEqualTo(1);
        assertThat(store.costRollups("DAY", now.minus(500, ChronoUnit.DAYS), now, 10)).hasSize(1);
        TenantContext.run(InCompany.OTHER, () ->
                assertThat(store.costRollups("DAY", now.minus(500, ChronoUnit.DAYS), now, 10)).hasSize(1));
    }

    @Test
    void sloIsStoredPerCompany() {
        PgObservabilityStore store = store();
        store.saveSlo(new ObsSlo("发布 SLO", 30, 0.99, 60_000, true));

        assertThat(store.findSlo()).get().satisfies(s -> {
            assertThat(s.name()).isEqualTo("发布 SLO");
            assertThat(s.windowDays()).isEqualTo(30);
            assertThat(s.targetSuccessRate()).isEqualTo(0.99);
            assertThat(s.p95BudgetMs()).isEqualTo(60_000);
            assertThat(s.enabled()).isTrue();
        });
        TenantContext.run(InCompany.OTHER, () -> assertThat(store.findSlo()).isEmpty());
    }

    @Test
    void rangeQueriesAndRetentionUseTheRangeNotTheWholeTable() {
        PgObservabilityStore store = store();
        Instant now = Instant.now();
        store.saveTrace(trace("task:old", ObsStatus.OK, now.minus(10, ChronoUnit.DAYS)));
        store.saveTrace(trace("task:fresh", ObsStatus.OK, now));
        store.saveSpan(span("s-old", "task:old", ObsKind.MODEL, now.minus(10, ChronoUnit.DAYS), now, ObsStatus.OK));
        store.saveSpan(span("s-fresh", "task:fresh", ObsKind.MODEL, now, now, ObsStatus.OK));
        store.saveModelCall(call("c-old", "task:old", "claude", 1.0, now.minus(10, ChronoUnit.DAYS)));
        store.saveModelCall(call("c-fresh", "task:fresh", "gpt", 2.0, now));
        store.saveQuality(quality("q-old", "task:old", QualityType.SUCCESS, 1, now.minus(10, ChronoUnit.DAYS)));

        assertThat(store.traces(now.minus(1, ChronoUnit.DAYS), now.plusSeconds(60), null, null, 10))
                .extracting(ObsTrace::id).containsExactly("task:fresh");
        assertThat(store.modelCallsBetween(now.minus(1, ChronoUnit.DAYS), now.plusSeconds(60), 10))
                .extracting(ObsModelCall::model).containsExactly("gpt");
        assertThat(store.spansBetween(now.minus(1, ChronoUnit.DAYS), now.plusSeconds(60), ObsKind.MODEL, 10))
                .extracting(ObsSpan::id).containsExactly("s-fresh");

        assertThat(store.deleteDetailBefore(now.minus(5, ChronoUnit.DAYS))).isEqualTo(1);
        assertThat(store.findTrace("task:old")).isEmpty();
        assertThat(store.findTrace("task:fresh")).isPresent();
        assertThat(store.spans("task:old")).isEmpty();
        assertThat(store.modelCalls("task:old")).isEmpty();
        assertThat(store.qualitySignals("task:old")).isEmpty();
    }

    @Test
    void tracesCanBeNarrowedToTheIsolationLevelTheirWorkerRanAt() {
        PgObservabilityStore store = store();
        Instant now = Instant.now();
        store.saveTrace(trace("task:gv", ObsStatus.OK, now));
        store.saveTrace(trace("task:dk", ObsStatus.OK, now));
        store.saveTrace(trace("task:none", ObsStatus.OK, now));
        store.saveSpan(new ObsSpan("s-gv", "task:gv", null, ObsKind.WORKER, "worker", null, 1, now, now.plusSeconds(5),
                ObsStatus.OK, null, null, null, null, null, null, null, null, Map.of("worker.isolation", "gvisor"), 1));
        store.saveSpan(new ObsSpan("s-dk", "task:dk", null, ObsKind.WORKER, "worker", null, 1, now, now.plusSeconds(5),
                ObsStatus.OK, null, null, null, null, null, null, null, null, Map.of("worker.isolation", "docker"), 1));
        store.saveSpan(span("s-none-model", "task:none", ObsKind.MODEL, now, now.plusSeconds(5), ObsStatus.OK));

        assertThat(store.traces(now.minusSeconds(60), now.plusSeconds(60), null, null, "gvisor", 10))
                .extracting(ObsTrace::id).containsExactly("task:gv");
        assertThat(store.traces(now.minusSeconds(60), now.plusSeconds(60), null, null, "none", 10)).isEmpty();
        assertThat(store.traces(now.minusSeconds(60), now.plusSeconds(60), null, null, null, 10))
                .extracting(ObsTrace::id).containsExactlyInAnyOrder("task:gv", "task:dk", "task:none");
    }

    private static ObsTrace trace(String id, ObsStatus status, Instant at) {
        return new ObsTrace(id, "TASK", id.substring("task:".length()), "ada", null, null, at,
                status == ObsStatus.RUNNING ? null : at.plusSeconds(30), status, Map.of("title", "写周报"));
    }

    private static ObsSpan span(String id, String trace, ObsKind kind, Instant from, Instant to, ObsStatus status) {
        return new ObsSpan(id, trace, null, kind, kind.name().toLowerCase(), null, 1, from, to, status, null,
                "claude", "anthropic", 10L, 20L, 0L, 0L, 0.5, Map.of("x", 1), 1);
    }

    private static ObsModelCall call(String id, String trace, String model, double cost, Instant at) {
        return new ObsModelCall(id, trace, null, model, "anthropic", Map.of("input", 1.0), 10, 20, 0, 0, cost, 100,
                1000, ObsStatus.OK, null, at);
    }

    private static QualitySignal quality(String id, String trace, QualityType type, double value, Instant at) {
        return new QualitySignal(id, trace, trace.substring("task:".length()), type, value, "SYSTEM", 1.0, at);
    }
}
