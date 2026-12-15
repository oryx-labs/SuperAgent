package com.superagent.observability;

import com.superagent.core.error.NotFoundException;
import com.superagent.core.observability.CostRollup;
import com.superagent.core.observability.LatencyRollup;
import com.superagent.core.observability.ObsExperimentAssignment;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.QualityRollup;
import com.superagent.core.task.TaskStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The numbers behind the pages, down to the SQL on H2: totals, rollups past retention, models, variants, access. */
class ObsQueryServiceTest {

    private final ObsH2 db = new ObsH2();
    private final TaskStore tasks = mock(TaskStore.class);
    private final ObsQueryService service = new ObsQueryService(db.detail, tasks, db.stats);
    private final Instant now = Instant.now();

    @Test
    void summaryCountsCostAndP95ComeFromTheDatabase() {
        TenantContext.run(ObsH2.COMPANY, () -> {
            db.detail.saveTrace(ObsH2.task("a", "ada", ObsStatus.OK, now.minusSeconds(60), 1_000, Map.of()));
            db.detail.saveTrace(ObsH2.task("b", "ada", ObsStatus.ERROR, now.minusSeconds(60), 3_000, Map.of()));
            db.detail.saveModelCall(ObsH2.call("task:a", "claude", 1.25, ObsStatus.OK, now.minusSeconds(30)));
            db.detail.saveModelCall(ObsH2.call("task:b", "gpt", 2.0, ObsStatus.OK, now.minusSeconds(30)));

            var s = service.summary(null, null, null);

            assertThat(s.traces()).isEqualTo(2);
            assertThat(s.successRate()).isEqualTo(0.5);
            assertThat(s.costUsd()).isEqualTo(3.25);
            assertThat(s.p95Ms()).isEqualTo(3_000);
            assertThat(s.fromRollups()).isFalse();
        });
    }

    @Test
    void pastTheDetailsRetentionTheRollupsCarryOn() {
        ObsSettingsService settings = mock(ObsSettingsService.class);
        when(settings.current()).thenReturn(ObsCompanySettings.defaults()); // 30 days of detail
        service.setSettings(settings);
        TenantContext.run(ObsH2.COMPANY, () -> {
            Instant old = now.minus(60, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS);
            db.detail.saveCostRollup(new CostRollup(old, "DAY", "claude", 3, 4.0, 100, 200));
            db.detail.saveLatencyRollup(new LatencyRollup(old, "DAY", "trace", 5, 1, 2, 3));
            db.detail.saveQualityRollup(new QualityRollup(old, "DAY", "general", "haiku", "SUCCESS", 5, 4));
            db.detail.saveTrace(ObsH2.task("a", "ada", ObsStatus.OK, now.minusSeconds(60), 1_000, Map.of()));
            db.detail.saveModelCall(ObsH2.call("task:a", "claude", 1.0, ObsStatus.OK, now.minusSeconds(30)));

            var s = service.summary(now.minus(Duration.ofDays(90)), now, null);

            assertThat(s.fromRollups()).isTrue();
            assertThat(s.traces()).isEqualTo(6);
            assertThat(s.done()).isEqualTo(5);
            assertThat(s.failed()).isEqualTo(1);
            assertThat(s.costUsd()).isEqualTo(5.0);
            // One person's view never adds the company-wide rollups.
            assertThat(service.summary(now.minus(Duration.ofDays(90)), now, "ada").fromRollups()).isFalse();
        });
    }

    @Test
    void modelsAndCostsGroupInSql() {
        TenantContext.run(ObsH2.COMPANY, () -> {
            db.detail.saveModelCall(ObsH2.call("task:a", "claude", 1.0, ObsStatus.OK, now));
            db.detail.saveModelCall(ObsH2.call("task:a", "claude", 1.0, ObsStatus.ERROR, now));
            db.detail.saveModelCall(ObsH2.call("task:b", "gpt", 3.0, ObsStatus.OK, now));

            assertThat(service.models(null, now.plusSeconds(60))).satisfiesExactly(
                    gpt -> assertThat(gpt.costUsd()).isEqualTo(3.0),
                    claude -> {
                        assertThat(claude.calls()).isEqualTo(2);
                        assertThat(claude.errorRate()).isEqualTo(0.5);
                    });
            assertThat(service.costs(null, now.plusSeconds(60))).extracting(r -> r.key()).containsExactly("gpt", "claude");
        });
    }

    @Test
    void experimentVariantsAreTheirTasksAsTheyRan() {
        service.setExperiments(db.experiments);
        TenantContext.run(ObsH2.COMPANY, () -> {
            db.experiments.saveAssignment(new ObsExperimentAssignment("a", "routing", "a", "haiku", now));
            db.experiments.saveAssignment(new ObsExperimentAssignment("b", "routing", "b", "sonnet", now));
            db.detail.saveTrace(ObsH2.task("a", "ada", ObsStatus.OK, now.minusSeconds(60), 1_000, Map.of()));
            db.detail.saveTrace(ObsH2.task("b", "ada", ObsStatus.ERROR, now.minusSeconds(60), 3_000, Map.of()));
            db.detail.saveModelCall(ObsH2.call("task:b", "sonnet", 2.0, ObsStatus.OK, now));

            var rows = service.experiments(null, now.plusSeconds(60));

            assertThat(rows).hasSize(2);
            assertThat(rows.get(1)).satisfies(b -> {
                assertThat(b.model()).isEqualTo("sonnet");
                assertThat(b.costUsd()).isEqualTo(2.0);
                assertThat(b.errorRate()).isEqualTo(1.0);
                assertThat(b.p95Ms()).isEqualTo(3_000);
            });
        });
    }

    @Test
    void aMemberSeesOnlyTheirOwnTaskTrace() {
        when(tasks.findTask("t1")).thenReturn(Optional.empty());
        TenantContext.run(ObsH2.COMPANY, () -> {
            db.detail.saveTrace(ObsH2.task("t1", "u1", ObsStatus.OK, now, 10, Map.of()));

            assertThat(service.trace("t1", "u1", false).id()).isEqualTo("task:t1");
            assertThatThrownBy(() -> service.trace("t1", "u2", false)).isInstanceOf(NotFoundException.class);
            assertThat(service.trace("t1", "u2", true).id()).isEqualTo("task:t1");
        });
    }

    @Test
    void aChatTraceIsForWhoeverMayOpenTheChat() {
        var agents = mock(com.superagent.core.agent.AgentStore.class);
        var members = mock(com.superagent.core.agent.AgentMemberStore.class);
        var agent = mock(com.superagent.core.agent.Agent.class);
        when(agent.id()).thenReturn("a1");
        when(agent.owner()).thenReturn("u1");
        when(agent.status()).thenReturn(com.superagent.core.agent.AgentStatus.ACTIVE);
        when(agents.find("a1")).thenReturn(Optional.of(agent));
        when(members.members("a1")).thenReturn(List.of(new com.superagent.core.agent.AgentMember("a1", "u3", "u1",
                true, now, now)));
        service.setAgentAccess(agents, members);
        TenantContext.run(ObsH2.COMPANY, () -> {
            db.detail.saveTrace(new ObsTrace("turn:s1:m1", "CHAT", "m1", "u4", "a1", null, now, now, ObsStatus.OK,
                    Map.of()));

            assertThat(service.traceById("turn:s1:m1", "u4", false).kind()).isEqualTo("CHAT"); // the sender
            assertThat(service.traceById("turn:s1:m1", "u1", false).id()).isEqualTo("turn:s1:m1"); // the owner
            assertThat(service.traceById("turn:s1:m1", "u3", false).id()).isEqualTo("turn:s1:m1"); // a collaborator
            assertThat(service.traceById("turn:s1:m1", "u2", true).id()).isEqualTo("turn:s1:m1"); // an admin
            assertThatThrownBy(() -> service.traceById("turn:s1:m1", "u2", false)).isInstanceOf(NotFoundException.class);
        });
    }
}
