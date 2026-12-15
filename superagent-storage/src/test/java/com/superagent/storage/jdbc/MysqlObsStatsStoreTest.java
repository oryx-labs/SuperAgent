package com.superagent.storage.jdbc;

import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatsStore;
import com.superagent.core.observability.ObsStatsStore.Dimension;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.QualityType;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * The aggregates computed in SQL (H2 in MySQL mode): counts, sums, exact nearest-rank percentiles, the median, the
 * joins between traces and the ledger, and that nothing crosses companies.
 */
@ExtendWith(InCompany.class)
class MysqlObsStatsStoreTest {

    private MysqlObservabilityStore detail;
    private MysqlObsStatsStore stats;
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private final Instant from = now.minus(1, ChronoUnit.DAYS);
    private final Instant to = now.plusSeconds(3600);

    @BeforeEach
    void setUp() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:obsstats-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        detail = new MysqlObservabilityStore(jdbc);
        stats = new MysqlObsStatsStore(jdbc);
        // Ten task runs of 1..10 seconds: 8 done, 1 failed, 1 stopped; ada has the first six, bob the rest.
        for (int i = 1; i <= 10; i++) {
            ObsStatus status = i == 9 ? ObsStatus.ERROR : i == 10 ? ObsStatus.CANCELLED : ObsStatus.OK;
            String user = i <= 6 ? "ada" : "bob";
            String flow = i <= 5 ? "general" : "coding";
            detail.saveTrace(new ObsTrace("task:t" + i, "TASK", "t" + i, user, "agent-" + user,
                    i <= 3 ? "apollo" : null, now.minusSeconds(600), now.minusSeconds(600).plusSeconds(i), status,
                    Map.of("title", "任务 " + i, "flow", flow, "model", i <= 5 ? "haiku" : "opus")));
            // Task i costs i dollars; t10's single call costs 30 — an anomaly against a median of 5.5.
            detail.saveModelCall(call("task:t" + i, i <= 5 ? "haiku" : "opus", i == 10 ? 30 : i, i * 100,
                    i == 7 ? ObsStatus.ERROR : ObsStatus.OK));
            detail.saveQuality(new QualitySignal(UUID.randomUUID().toString(), "task:t" + i, "t" + i,
                    QualityType.SUCCESS, status == ObsStatus.OK ? 1 : 0, "SYSTEM", 1.0, now));
        }
        detail.saveTrace(new ObsTrace("task:running", "TASK", "running", "ada", null, null, now, null,
                ObsStatus.RUNNING, Map.of()));
        for (int i = 1; i <= 4; i++) {
            detail.saveSpan(new ObsSpan("s" + i, "task:t" + i, null, ObsKind.MODEL, "turn", i <= 2 ? "execute" : "check",
                    1, now, now.plusMillis(i * 1000L), ObsStatus.OK, null, null, null, null, null, null, null, null,
                    Map.of(), 1));
        }
    }

    @Test
    void totalsPercentileAndCostAreComputedInTheDatabase() {
        ObsStatsStore.TraceTotals t = stats.traces(from, to, null);
        assertThat(t.traces()).isEqualTo(11);
        assertThat(t.done()).isEqualTo(8);
        assertThat(t.failed()).isEqualTo(1);
        assertThat(t.running()).isEqualTo(1);
        assertThat(t.p95Ms()).isEqualTo(10_000); // nearest rank of 10 finished: ceil(9.5) = the 10th

        assertThat(stats.traces(from, to, "bob").traces()).isEqualTo(4);
        assertThat(stats.calls(from, to, null).costUsd()).isEqualTo(1 + 2 + 3 + 4 + 5 + 6 + 7 + 8 + 9 + 30);
        assertThat(stats.calls(from, to, "ada").costUsd()).isEqualTo(21);

        ObsStatsStore.Latency l = stats.latency(from, to);
        assertThat(l.count()).isEqualTo(10);
        assertThat(l.p50Ms()).isEqualTo(5_000);
        assertThat(l.p99Ms()).isEqualTo(10_000);
    }

    @Test
    void modelsAndDrillDownsGroupInSql() {
        assertThat(stats.models(from, to)).satisfiesExactly(
                opus -> {
                    assertThat(opus.model()).isEqualTo("opus");
                    assertThat(opus.calls()).isEqualTo(5);
                    assertThat(opus.errors()).isEqualTo(1);
                    assertThat(opus.p95Ms()).isEqualTo(1_000);
                },
                haiku -> assertThat(haiku.costUsd()).isEqualTo(15));

        assertThat(stats.groups(from, to, Dimension.USER, 10)).satisfiesExactly(
                bob -> {
                    assertThat(bob.key()).isEqualTo("bob");
                    assertThat(bob.traces()).isEqualTo(4);
                    assertThat(bob.done()).isEqualTo(2);
                    assertThat(bob.failed()).isEqualTo(1);
                    assertThat(bob.costUsd()).isEqualTo(54);
                    assertThat(bob.p95Ms()).isEqualTo(10_000);
                },
                ada -> assertThat(ada.traces()).isEqualTo(7));
        assertThat(stats.groups(from, to, Dimension.PROJECT, 10)).extracting(ObsStatsStore.GroupRow::key)
                .containsExactly(null, "apollo"); // no project costs more here than apollo's 1+2+3
        assertThat(stats.groups(from, to, Dimension.MODEL, 10).get(0).traces()).isEqualTo(5);
        assertThat(stats.groups(from, to, Dimension.STEP, 10)).satisfiesExactly(
                check -> {
                    assertThat(check.key()).isEqualTo("check");
                    assertThat(check.p95Ms()).isEqualTo(4_000);
                },
                execute -> assertThat(execute.traces()).isEqualTo(2));
    }

    @Test
    void qualityGroupsByTheRunsWorkTypeAndModel() {
        assertThat(stats.quality(from, to, false)).singleElement().satisfies(q -> {
            assertThat(q.type()).isEqualTo("SUCCESS");
            assertThat(q.count()).isEqualTo(10);
            assertThat(q.sum()).isEqualTo(8);
        });
        Map<String, Double> rate = new HashMap<>();
        stats.quality(from, to, true).forEach(q -> rate.put(q.flow() + "/" + q.model(), q.sum() / q.count()));
        assertThat(rate).containsEntry("general/haiku", 1.0);
        assertThat(rate.get("coding/opus")).isCloseTo(0.6, within(1e-9));
    }

    @Test
    void costSplitMedianAndCostlyTasks() {
        ObsStatsStore.CostSplit s = stats.costSplit(from, to);
        assertThat(s.failedRunUsd()).isEqualTo(9 + 30);     // the failed and the stopped run
        assertThat(s.errorCallUsd()).isEqualTo(7);          // an errored call in a run that still succeeded
        assertThat(s.successes()).isEqualTo(8);
        assertThat(s.successCostUsd()).isEqualTo(1 + 2 + 3 + 4 + 5 + 6 + 7 + 8);
        assertThat(s.medianTaskUsd()).isEqualTo(5.5);
        assertThat(stats.costlyTasks(from, to, 5.5 * 3, 10)).singleElement().satisfies(t -> {
            assertThat(t.traceId()).isEqualTo("task:t10");
            assertThat(t.title()).isEqualTo("任务 10");
        });
    }

    @Test
    void anotherCompanySeesNoneOfIt() {
        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(stats.traces(from, to, null).traces()).isZero();
            assertThat(stats.calls(from, to, null).costUsd()).isZero();
            assertThat(stats.groups(from, to, Dimension.USER, 10)).isEmpty();
            assertThat(stats.costSplit(from, to).medianTaskUsd()).isZero();
        });
    }

    private ObsModelCall call(String trace, String model, double cost, int ms, ObsStatus status) {
        return new ObsModelCall(UUID.randomUUID().toString(), trace, null, model, "anthropic", Map.of(), 10, 20, 0, 0,
                cost, null, ms, status, status == ObsStatus.ERROR ? "timeout" : null, now.minusSeconds(300));
    }
}
